#!/usr/bin/env bash
# Releases ibs-api on a server and keeps the last working image, so a bad release can be undone.
#
#   deploy    pull the image the server's compose file names and start it. If the application
#             does not come up, the image that was running is put back and the script exits 1.
#   rollback  put back the previous working image. It is kept on this server as <image>:previous,
#             so no registry and no rebuild are needed. Run it again to return to the newer image.
#   status    show what is running and what rollback would use.
#
# Disk: two application images stay on the server (running + previous). Older ones are removed.
# The database is not touched. An image that goes back runs against the schema the newer one
# left, so a migration must keep the previous release working (add first, remove a release later).
#
# CI runs this (deploy-prod.yml, deploy-staging.yml). By hand, from the laptop:
#   ssh ibsadmin@92.205.59.234 'bash -s -- rollback' < scripts/ops/deploy.sh
#   ssh ibsadmin@92.205.59.234 'bash -s -- status'   < scripts/ops/deploy.sh
set -uo pipefail

APP_DIR="${APP_DIR:-/home/ibsadmin/ibs-api}"
SERVICE="${SERVICE:-ibs-api}"
START_TIMEOUT="${START_TIMEOUT:-300}"   # seconds to wait for the application
MIN_FREE_MB="${MIN_FREE_MB:-1024}"      # refuse to pull with less free disk than this

stop() { echo "STOP: $*"; exit 2; }

cid() { docker compose ps -aq "$SERVICE" 2>/dev/null | head -1; }
image_id() { docker image inspect -f '{{.Id}}' "$1" 2>/dev/null; }
running_image() { local c; c=$(cid); [ -n "$c" ] && docker inspect -f '{{.Image}}' "$c" 2>/dev/null; }
started_at() { docker inspect -f '{{.State.Status}} {{.State.StartedAt}}' "$1" 2>/dev/null; }

describe() {
  docker image inspect -f '{{slice .Id 7 19}}  built {{slice .Created 0 16}}  commit {{with index .Config.Labels "org.opencontainers.image.revision"}}{{slice . 0 7}}{{else}}?{{end}}' "$1" 2>/dev/null || echo "(none)"
}

# The application answers HTTP on its own port (any status counts).
answers() {
  local port
  port=$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$1" | sed -n 's/^SERVER_PORT=//p' | tail -1)
  docker exec "$1" wget -q -S -T 5 -O /dev/null "http://127.0.0.1:${port:-8381}/" 2>&1 | grep -q 'HTTP/'
}

running_ok() { local c; c=$(cid); [ -n "$c" ] && [[ "$(started_at "$c")" == running* ]] && answers "$c"; }

# Up = it answers, and 15 seconds later it still answers without having restarted.
wait_started() {
  local c first now deadline=$((SECONDS + START_TIMEOUT))
  sleep 5
  c=$(cid); [ -n "$c" ] || return 1
  first=$(started_at "$c")
  while [ "$SECONDS" -lt "$deadline" ]; do
    now=$(started_at "$c")
    [ "$now" = "$first" ] && [[ "$now" == running* ]] || return 1
    if answers "$c"; then
      sleep 15
      [ "$(started_at "$c")" = "$first" ] && answers "$c" && return 0
      return 1
    fi
    sleep 5
  done
  return 1
}

why() {
  echo "last lines of the application log:"
  docker logs --tail 400 "$(cid)" 2>&1 | grep -E "Caused by|APPLICATION FAILED|Description:|Action:|ERROR" | cut -c1-300 | tail -12
}

status() {
  echo "running:  $(describe "$(running_image)")"
  echo "previous: $(describe "$PREVIOUS")"
}

deploy() {
  local free prev new prev_ok=no registry="${REF%%/*}"
  [ -z "${EXPECT_IMAGE:-}" ] || [ "$REF" = "$EXPECT_IMAGE" ] ||
    stop "the compose file here runs $REF but the pipeline built $EXPECT_IMAGE. Nothing was changed."
  free=$(df -Pm "$(docker info -f '{{.DockerRootDir}}')" | awk 'NR==2 {print $4}')
  [ "${free:-0}" -ge "$MIN_FREE_MB" ] || stop "only ${free} MB of disk free (need $MIN_FREE_MB). Nothing was changed."

  prev=$(running_image)
  running_ok && prev_ok=yes

  if [ -n "${GHCR_TOKEN:-}" ]; then
    printf '%s' "$GHCR_TOKEN" | docker login "$registry" -u "${GHCR_USER:-ci}" --password-stdin >/dev/null 2>&1 ||
      stop "login to $registry failed. Nothing was changed."
    trap 'docker logout "$registry" >/dev/null 2>&1' EXIT
  fi
  docker compose pull -q "$SERVICE" || stop "could not pull $REF. Nothing was changed."
  new=$(image_id "$REF")

  # No 'down': only containers whose image or settings changed are recreated.
  docker compose up -d --remove-orphans || echo "docker compose up reported an error"
  if wait_started; then
    # The image that was serving until now becomes the rollback image.
    if [ "$prev_ok" = yes ] && [ "$prev" != "$new" ]; then docker tag "$prev" "$PREVIOUS"; fi
    docker image prune -f >/dev/null
    echo "RESULT: released"; status
    return 0
  fi

  echo "RESULT: the new image did NOT start."; why
  if [ -n "$prev" ] && [ "$prev" != "$new" ]; then
    echo "putting the image that was running back ..."
    docker tag "$prev" "$REF"
    docker compose up -d --remove-orphans >/dev/null 2>&1
    if wait_started; then echo "RESULT: ROLLED BACK, the earlier image is serving again"
    else echo "RESULT: the earlier image did not start either. The server needs attention now."; why; fi
    docker image prune -f >/dev/null
  else
    echo "There is no other image to put back (first release here, or the same image as before:"
    echo "then the cause is in .env, the compose file or the database, not in the image)."
  fi
  status
  return 1
}

rollback() {
  local cur target
  target=$(image_id "$PREVIOUS") || true
  [ -n "$target" ] || stop "no rollback image on this server ($PREVIOUS)."
  cur=$(running_image)
  [ "$cur" != "$target" ] || stop "the rollback image is already the one running."

  docker tag "$PREVIOUS" "$REF"
  docker compose up -d --remove-orphans >/dev/null 2>&1
  if wait_started; then
    # Swap, so running this again returns to the image that was just replaced.
    if [ -n "$cur" ]; then docker tag "$cur" "$PREVIOUS"; fi
    echo "RESULT: ROLLED BACK"; status
    echo "The next push to the branch releases the newest build again; fix or revert the commit first."
    return 0
  fi
  echo "RESULT: the rollback image did NOT start."; why
  if [ -n "$cur" ]; then
    docker tag "$cur" "$REF"
    docker compose up -d --remove-orphans >/dev/null 2>&1
    wait_started && echo "The image from before the rollback is serving again." || echo "It did not start either. The server needs attention now."
  fi
  status
  return 1
}

# Everything runs from main, so the whole file is read before any command can consume stdin.
main() {
  cd "$APP_DIR" || stop "$APP_DIR not found"
  REF=$(docker compose config --images "$SERVICE" 2>/dev/null | head -1)
  [ -n "$REF" ] || stop "docker compose in $APP_DIR does not name an image for $SERVICE"
  PREVIOUS="${REF%:*}:previous"

  case "${1:-status}" in
    deploy)   deploy ;;
    rollback) rollback ;;
    status)   status ;;
    *)        stop "usage: deploy.sh deploy | rollback | status" ;;
  esac
}

main "$@"
