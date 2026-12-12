# IBS Hotspot: Payment → Connectivity — Forensic Status Report

**Scope:** Every diagnosis raised across this engagement, checked against every piece of hard evidence produced (pgAdmin queries, `debug_session.pdf`'s manual success, this session's "paid but not connected" result), organized by the six gates a subscriber must pass through, with a status verdict on each and a single sequenced way forward.

---

## 0. Executive summary

Two things are now *proven*, not theorized:

1. **The network stack can deliver real internet.** `debug_session.pdf` is hard proof: `78:F2:38:8C:D1:BC` browsed 15m3s with RADIUS Flag `R` confirmed; `A0:D3:7A:F1:20:93` transferred 6.2 MB with a real `Acct-Interim-Update`. This was achieved with **manual SQL**, not application code.
2. **A payment can now complete end-to-end financially.** Your latest attempt got a successful payment after selectively applying some of the above — meaning at least one of the changes made (either from `debug_session.pdf`'s list or the earlier company-context work) is real and load-bearing.

What's still missing is the **automated pipeline reliably reproducing gate 1's exact database state** for *every* purchase, not just the one MAC you hand-tuned. That gap is fully explained below, gate by gate, with each cause tagged **CONFIRMED** (we have direct evidence), **PLAUSIBLE** (consistent with evidence, not isolated), or **ASSERTED** (from the doc, not independently verified in this conversation).

One clarifying input would sharpen everything below considerably — see §4 — but nothing here is blocked on it.

---

## 1. The six-gate model

Your own `IBS_ACCOUNTING_101` doc already defines the correct mental model (§43, "Fully Connected"): financial success, tenant/entitlement, AAA authorization, network delivery, and session state are **separate, correlated states — never one status field.** Everything below is organized against that model, because it's exactly why "payment succeeded" and "internet works" are different gates that can each fail independently:

```
GATE 1: FINANCIAL      — STK push fires, M-Pesa takes money, callback settles the ledger
GATE 2: TENANT CONTEXT — companyId/stationId/routerId correctly resolved and carried through
GATE 3: AAA — radcheck  — FreeRADIUS Access-Accept (password, Simultaneous-Use, Login-Time)
GATE 4: AAA — radreply  — MikroTik gets a valid queue + timeout, keeps MAC session binding
GATE 5: NETWORK         — router hotspot profile actually presents/authenticates via RADIUS
GATE 6: SESSION         — hotspot_session status + background scheduler don't self-destruct it
```

---

## 2. Causality trace — every diagnosis vs. the evidence

### Gate 1 — Financial (STK push / "not configured")

| Diagnosis | Source | Evidence | Status |
|---|---|---|---|
| Two-endpoint split (`/initiate` + `/trigger-payment`) loses company context before STK push | `Payment_Integration_analysis.pdf` | `hotspot_session.company_id` was found correctly populated (`CMP-BDK-001`) on every sampled row, including the ones that reached `PENDING_USER_PIN`/`PAID_PROVISIONING_FAILED` — so *session-side* resolution works for Bedak's device. The literal "not configured" text has never appeared in a `trigger_payments` row we've queried. | **PLAUSIBLE as the general failure class, but the specific screenshot case is now better explained by the device-reprovisioning finding below** |
| Freshly reprovisioned MikroTik (new VPN IP) still mapped to `CMP-BDK-001` in the device table, when it's physically now Adrinold's | Your last message | `payment_accounts` for `provider='MPESA'` contains exactly **two rows**, with `company_id` values `11111111-…` and `33333333-…` — placeholder-shaped UUIDs, not real company keys. Neither obviously maps to `CMP-BDK-001`/`CMP-ADR-001`/`CMP-BSM-001`. | **CONFIRMED that Adrinold (and possibly everyone) has no real, matchable `payment_accounts` row** — this alone is sufficient to produce "not configured" the moment a request resolves to that company, independent of any decoupling bug |

**Read:** the fail-closed guard is doing its job. The gap is upstream — device identity is stale (P0/P1, already scoped last turn) and `payment_accounts` looks like it's still holding seed/placeholder rows rather than real per-company Paybills.

### Gate 2 — Tenant context propagation

| Diagnosis | Evidence | Status |
|---|---|---|
| `trigger_payments.company_id`/`station_id` never populated | 100% of 5 sampled rows (Sep 15–22) show `null`/`null`, while the *matching* `hotspot_session` row (same timestamp, same device) shows a real value (`CMP-BDK-001`, `STATION-001`) | **CONFIRMED, proven, not a race condition** — it's copy-forward that never happens, in every case sampled |
| `router_id` vs `device_id` naming mismatch between `trigger_payments` (`router_id`) and `hotspot_session` (`device_id`) for what appears to be the same concept | Column listings from both tables | **CONFIRMED as an inconsistency** — worth resolving in the same patch so the copy-forward isn't copying between two fields that were never meant to line up |

### Gate 3 — AAA / `radcheck`

| Diagnosis | Evidence | Status |
|---|---|---|
| Automated pipeline writes `voucherCode` as `Cleartext-Password` instead of the MAC itself, breaking symmetrical MAC-auth | `debug_session.pdf`: swapping to `Cleartext-Password := <MAC>` is what flipped Access-Reject → Access-Accept for real | **ROOT CAUSE PROVEN** by direct before/after test on live hardware |
| `ConcurrentUserLimit` is an invalid FreeRADIUS attribute name and causes an unconditional reject when present | Same doc; purging it was one of the 4 changes that produced the working session | **ROOT CAUSE PROVEN.** Likely mechanism: `hotspot_session` has a real column literally named `concurrent_user_limit` (confirmed in the schema dump) — if the code derives the RADIUS attribute name from that column/field name instead of an explicit mapping to `Simultaneous-Use`, that's exactly how an invalid vendor-style name ends up in `radcheck`. Worth confirming with one grep. |
| `Login-Time := "string"` causes a syntax-level reject | Same doc | **ROOT CAUSE PROVEN**, and notably the *third* independent sighting of a literal `"string"` value leaking into production data in this engagement (see the callout below) |

### Gate 4 — AAA / `radreply`

| Diagnosis | Evidence | Status |
|---|---|---|
| `Mikrotik-Rate-Limit = "string"` crashes RouterOS queue creation | `debug_session.pdf`; fixing to `10M/10M` was part of the working combination | **ROOT CAUSE PROVEN** |
| `User-Name` present in `radreply` overrides the router's MAC-bound session state | Same doc | **ROOT CAUSE PROVEN** |
| `Session-Timeout` needed as a real countdown value | Same doc | **ROOT CAUSE PROVEN** |

> **Callout — the `"string"` leak is one bug wearing three costumes.** You've now independently observed the literal text `"string"` where a real value belongs in: (1) the captive-portal UI ("Validity: **1 string**" on the KES 1 HOTSPOT INUA package), (2) `radreply.Mikrotik-Rate-Limit`, (3) `radcheck.Login-Time`. That pattern — a schema/type placeholder surviving into real data — is the signature of an OpenAPI/Swagger example value (or a DTO field never bound from the actual request) getting serialized instead of the real field. **Find the one upstream spot this originates and you likely close all three, rather than patching each symptom separately.** Grep for the literal string `"string"` across the DTOs/mappers between the package-selection response and whatever builds the RADIUS insert payload — that's almost certainly a single shared class.

### Gate 5 — Network / router profile

| Diagnosis | Evidence | Status |
|---|---|---|
| `mac-auth-mode` must be `mac-as-username-and-password`, not `mac-as-username` (which sends an empty password) | `debug_session.pdf` | **PROVEN on `Mombasa-Starlink-Edge-01` specifically.** This is a **router config item**, not application code — it needs to be verified in your provisioning template (`config.rsc`) and confirmed applied fleet-wide, not just on the one router that was hand-tuned. |

### Gate 6 — Session lifecycle

| Diagnosis | Evidence | Status |
|---|---|---|
| `hotspot_session.session_status` must reach `ACTIVE` with a future `expires_at`, or a cleanup scheduler deletes the `radcheck` rows before/during the session | `debug_session.pdf` | **ASSERTED and plausible** — this is exactly the job the `HotspotProvisioningEventListener` I gave you two turns ago is meant to do (flip session to `ACTIVE` only *after* RADIUS provisioning succeeds). Worth confirming the scheduler's deletion window doesn't race a session that's legitimately still in `PENDING` for a few seconds during normal processing. |

### Schema-level items (asserted, not yet independently verified here)

- `radacct` missing `UNIQUE (acctuniqueid)` → `ON CONFLICT` target error (Postgres `42P10`), aborting accounting. Cheap to just ship as `V59`.
- `HotspotRadiusService` occasionally throwing `"No value specified for parameter 3"` — this is a classic JDBC positional-parameter bug: a hand-built `PreparedStatement` with `?` placeholders where one insert in a batch has fewer bound values than placeholders. **This is exactly the failure mode that a batch-of-entities approach (below) eliminates structurally** — it's not something you patch by counting `?`s more carefully, it's something you stop being able to get wrong.

### One thing in `debug_session.pdf` I'd *not* follow as written

Its §5 item 3 says to ensure `MPESA_SHORTCODE` and multi-company Paybill variables are loaded via `.env`/`docker-compose.yml`. That's the **pre-hardening, single-tenant pattern** — per your own recently-shipped M-Pesa hardening work, credentials are supposed to come exclusively from `payment_accounts` per company, with env vars demoted to legacy fallback only. Re-introducing a global `MPESA_SHORTCODE` risks quietly undoing the R-09 fail-closed, no-default-merchant guarantee you just built. Fix the `payment_accounts` rows instead (Gate 1, above) — don't reach for env vars.

---

## 3. The honest status ledger

| Gate | Root cause identified? | Fix designed? | Fix shipped/confirmed? |
|---|:---:|:---:|:---:|
| 1. Financial / payment_accounts | ✅ | ✅ (P0/P1, prior turn) | ❌ |
| 2. Tenant context copy-forward | ✅ | ✅ (P2, prior turn) | ❌ |
| 3. radcheck attributes | ✅ | ✅ (below) | ⚠️ "selectively" — unconfirmed which |
| 4. radreply attributes | ✅ | ✅ (below) | ⚠️ "selectively" — unconfirmed which |
| 5. Router profile | ✅ | N/A (config, not code) | ⚠️ confirmed on 1 router only |
| 6. Session lifecycle/scheduler | plausible | ✅ (event listener, prior turn) | ❌ |
| radacct unique constraint | asserted | ✅ (V59) | ❌ |
| `"string"` leak (3 sightings) | mechanism hypothesized | not yet located | ❌ |

Nothing in row 3–4 is confirmed shipped, which is the most likely explanation for "successful payment, no internet" — even one of the seven `radcheck`/`radreply` rules being unenforced is enough to break the whole chain, since your own comparative matrix shows these are AND conditions, not independent partial credit.

---

## 4. The one input that would sharpen this whole document

Two short answers would let me stop inferring and start confirming:

1. **Which specific items from `debug_session.pdf`'s "Permanent Mitigation" list did you actually ship** (vs. still only tested manually)? A checkbox list against: password=MAC, `Simultaneous-Use` not `ConcurrentUserLimit`, `Login-Time` omission guard, `Mikrotik-Rate-Limit` default, `Session-Timeout` value, `User-Name` omission, `radacct` unique constraint.
2. **The `paymentId`/MAC/`checkout_request_id` of the "successful payment, no internet" attempt** — so the diagnostic in §5 points at the actual row instead of a hypothetical one.

---

## 5. Immediate diagnostic — pin down exactly where the latest attempt stalled

Run against the specific transaction from your last successful payment (substitute the identifiers once you have them):

```sql
-- Gate 1/2: did settlement happen, and with what tenant context?
SELECT id, customer_number, company_id, station_id, router_id, status,
       checkout_request_id, mpesa_receipt, voucher_code, datecreated
FROM trigger_payments
WHERE checkout_request_id = '<latest checkout_request_id>';

-- Gate 6: session state
SELECT id, session_status, mac_address, company_id, station_id, device_id,
       payment_id, voucher_code, expires_at
FROM hotspot_session
WHERE payment_id = '<trigger_payments.id from above>';

-- Gate 3/4: what actually landed in radcheck / radreply for that MAC
SELECT username, attribute, op, value FROM radcheck
WHERE username IN ('<mac_address>', '<voucher_code>') ORDER BY username, attribute;

SELECT username, attribute, op, value FROM radreply
WHERE username IN ('<mac_address>', '<voucher_code>') ORDER BY username, attribute;

-- Gate 3: did FreeRADIUS actually see and reject/accept the request?
-- (tail the FreeRADIUS debug log around this timestamp — look specifically
--  for "invalid" / "rejecting" / the exact Access-Accept or Access-Reject line)
```

Whichever of these four queries comes back wrong or empty tells you precisely which gate to fix next — no more guessing across the whole chain at once.

---

## 6. The permanent fix — `HotspotRadiusService.java`

This enforces every rule from your comparative matrix, is safe to call per-purchase (not a bulk global `UPDATE`), and uses entity batch upserts instead of hand-built positional-parameter SQL — which is what eliminates the `"No value specified for parameter 3"` failure class structurally rather than by careful counting.

```java
package com.ikonex.ibs_api.hotspot.service;

import com.ikonex.ibs_api.radius.entity.RadCheckEntry;
import com.ikonex.ibs_api.radius.entity.RadReplyEntry;
import com.ikonex.ibs_api.radius.repository.RadCheckRepository;
import com.ikonex.ibs_api.radius.repository.RadReplyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Encodes debug_session.pdf's proven success state as enforced code, not tribal
 * knowledge. Every rule below corresponds to a specific row in the comparative
 * matrix ("What Worked" column) — the reasons are in the Javadoc so nobody
 * "helpfully" reverts one in isolation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotRadiusService {

    private static final DateTimeFormatter EXPIRY_FORMAT =
            DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH);
    private static final String DEFAULT_RATE_LIMIT = "10M/10M";
    private static final int DEFAULT_DURATION_SECONDS = 3600;

    private final RadCheckRepository radCheckRepository;
    private final RadReplyRepository radReplyRepository;

    @Transactional
    public void provisionHotspotSubscriber(String macAddress, String voucherCode,
                                            int durationSeconds, String rateLimit) {

        String identity = normalizeMac(macAddress);   // symmetrical MAC-auth identity
        int safeDuration = durationSeconds > 0 ? durationSeconds : DEFAULT_DURATION_SECONDS;

        // Rule: never let a schema-placeholder value ("string", blank, null) reach RADIUS.
        String safeRate = isRealValue(rateLimit) ? rateLimit.trim() : DEFAULT_RATE_LIMIT;

        String expiryEat = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"))
                .plusSeconds(safeDuration)
                .format(EXPIRY_FORMAT);

        // --- radcheck: password MUST equal the identity itself (symmetrical MAC-auth) ---
        List<RadCheckEntry> checks = List.of(
                RadCheckEntry.of(identity, "Cleartext-Password", ":=", identity),
                // Simultaneous-Use — NEVER "ConcurrentUserLimit" (not a real RADIUS
                // attribute; FreeRADIUS unconditionally rejects on an unrecognised name).
                RadCheckEntry.of(identity, "Simultaneous-Use", ":=", "10"),
                RadCheckEntry.of(identity, "Expiration", ":=", expiryEat)
                // Login-Time intentionally omitted — never write "string" or blank here;
                // omitting the attribute entirely is the safe default, not a fake range.
        );
        radCheckRepository.upsertAll(checks); // ON CONFLICT (username, attribute) DO UPDATE

        // --- radreply: valid queue + timeout, and NEVER a User-Name override ---
        List<RadReplyEntry> replies = List.of(
                RadReplyEntry.of(identity, "Mikrotik-Rate-Limit", "=", safeRate),
                RadReplyEntry.of(identity, "Session-Timeout", "=", String.valueOf(safeDuration))
                // User-Name intentionally omitted — writing it here overrides the
                // router's MAC-bound session state (proven failure mode).
        );
        radReplyRepository.upsertAll(replies);

        log.info("Provisioned RADIUS access: identity={} rate={} durationSec={} expiryEat={}",
                identity, safeRate, safeDuration, expiryEat);
    }

    private String normalizeMac(String mac) {
        return mac == null ? null : mac.trim().toUpperCase();
    }

    private boolean isRealValue(String v) {
        return v != null && !v.isBlank() && !"string".equalsIgnoreCase(v.trim());
    }
}
```

```java
// RadCheckEntry.java / RadReplyEntry.java — fixed-shape records, not positional SQL
public record RadCheckEntry(String username, String attribute, String op, String value) {
    public static RadCheckEntry of(String u, String a, String o, String v) {
        return new RadCheckEntry(u, a, o, v);
    }
}
```

```java
// Repository upsert — one round trip per purchase (2 identities × ~3 rows = 6 rows),
// not a bulk table-wide UPDATE. This is what actually answers your scalability
// question: at 5k+ concurrent sessions the risk isn't "one UPDATE touching too many
// rows" (each purchase only ever touches its own handful) — it's FreeRADIUS hitting
// Postgres on every single Access-Request. Your own IBS_ACCOUNTING_101 doc (§42)
// already specced the real answer: a Redis-backed radius:subscriber:{identity}
// cache populated on provisioning, with FreeRADIUS reading Redis instead of
// Postgres per-auth. That's not yet wired for hotspot — worth doing once this
// correctness pass ships, not before.
@Modifying
@Query(value = """
    INSERT INTO radcheck (username, attribute, op, value)
    VALUES (:username, :attribute, :op, :value)
    ON CONFLICT (username, attribute) DO UPDATE SET value = EXCLUDED.value
    """, nativeQuery = true)
void upsert(@Param("username") String username, @Param("attribute") String attribute,
            @Param("op") String op, @Param("value") String value);
```

```sql
-- V59__radacct_unique_constraint.sql (matches your existing numbering)
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'uq_radacct_acctuniqueid'
    ) THEN
        ALTER TABLE radacct ADD CONSTRAINT uq_radacct_acctuniqueid UNIQUE (acctuniqueid);
    END IF;
END $$;
```

---

## 7. Way forward — sequenced

Reconciled against your three stated approach-plan points, and against the active `multitenancy` workstream (`feat/multi-tenancy`, `tenant_id` UUID cutover planned at M3) so nothing here becomes throwaway work.

1. **Today — close the AAA gates (§6).** Ship the `HotspotRadiusService` rewrite and `V59`. This is what your own manual test already proved works; it just needs to stop being manual. Independent of, and not blocked by, the multi-tenancy migration.
2. **Today — locate the `"string"` leak (Gate 3/4 callout).** One shared root cause, three symptoms. Highest leverage single fix in this whole report.
3. **This week — Gates 1/2 (P0–P2 from last turn).** Populate real `payment_accounts` rows per company (not the two placeholder UUIDs), fix the stale device→company mapping for the reprovisioned router, and patch the `trigger_payments` copy-forward gap.
   - **Sequencing note against `multitenancy.md`:** these columns (`company_id`, `station_id`, `router_id`/`device_id`) are exactly what M1–M14 will touch when `tenant_id` (UUID) lands. Don't build the new `router_company_assignment` effective-dated table against throwaway varchar codes if the cutover is imminent — but *do* still patch the copy-forward gap now, since that's a correctness bug independent of which key type is authoritative, and leaving it unpatched means the migration inherits still-null historical data. Backfilling clean data now makes M3's atomic cutover safer, not redundant.
4. **This week — session lifecycle (Gate 6).** Ship the `HotspotProvisioningEventListener` pattern from two turns ago; confirm the cleanup scheduler's window against a session still legitimately in `PENDING`.
5. **Verify, not assume — router fleet.** Confirm `mac-auth-mode=mac-as-username-and-password` in the actual provisioning `.rsc` template (not just on the one hand-tuned router), so every future device gets it by default.
6. **After correctness, not before — RADIUS performance.** The Redis `AuthProfile` cache from `IBS_ACCOUNTING_101` §42 is the real answer to 5k+ concurrent sessions; batch-safe upserts (§6) are necessary but not sufficient at that scale on their own.

---

## 8. New evidence this turn — router provisioning template (`ai_studio_code.txt`)

**Note on the StackOverflow link:** couldn't fetch it — `stackoverflow.com` isn't reachable from here (site-blocked, not content-specific). If there's a pattern or accepted answer in there you want folded in, paste the excerpt and I'll incorporate it rather than guess at content I can't see.

### 8.1 This is very likely the exact device from last turn's "reprovisioned to Adrinold" report

`RouterIdentity = "ADRINOLD-WESTLANDS"`, and the injected captive-portal HTML titles itself "Sign in to IKONEX SYSTEMS" and redirects to `beesmartbedak.com/hotspot?mac=$(mac)&ip=$(ip)&...` — the same title and domain as the very first screenshot in this engagement. This is either the actual failing device or its direct template sibling.

### 8.2 The concrete mechanism — one portal domain shared across every tenant

`PortalDomain = "beesmartbedak.com"` is a hardcoded literal in this "master" template. It does **not** vary with `RouterIdentity` — every router built from this script (Bedak's, Beesmart's, now Adrinold's) points at the same domain. That's very likely *why* `hotspot_session.company_id` kept resolving to `CMP-BDK-001` after this device was physically reprovisioned to Adrinold: if any part of the company-resolution chain reads the Host header / portal domain instead of a durable per-device identity, a domain shared across tenants can only ever answer with whichever company the backend already has it mapped to — regardless of which router actually served the request.

This upgrades gates 1 and 2 from "confirmed bug, mechanism unclear" to **confirmed bug, mechanism identified**: domain is not a valid tenant-identity signal in this deployment, and something in the resolution path is currently treating it as one.

### 8.3 A second, independent structural risk — two router-fleet generations on different VPN subnets

Against the original `config.rsc` from the start of this engagement:

| | Original (`beesmartc17`) | New master template |
|---|---|---|
| VPN subnet | `10.9.0.0/24` | `10.8.0.0/16` |
| Central server VPN IP | `10.9.0.1` | `10.8.0.1` |
| Provisioning source domain | `beesmartc.centipidtechnologies.com` | `beesmartbedak.com` |
| RADIUS secret | per-router, embedded in a signed download URL | one literal, shared across every router |
| Payment walled-garden | Paystack domains | correct Safaricom M-Pesa CIDRs |
| RADIUS hardening | none | `require-message-authenticator=yes-for-request-resp` (v7-only) |

A router still on the first-generation template and one freshly (re)provisioned with the new one are, structurally, two different fleets — different VPN numbering, different domain pattern, different secret model. If the device/station registry was built against the first generation's addressing, a device migrated to the second generation can easily land exactly as observed: same `device_id`, new physical hardware, stale company. This is very likely a real, scoped contributor to the "device table won't let go of stale info" issue flagged as a by-the-way last turn — worth treating as load-bearing, not a side note.

Two follow-ons worth checking directly rather than assuming:

- Does FreeRADIUS's `clients.conf` have a correct stanza for **every** router's actual current secret across both generations? A new-generation router hitting an entry still expecting the old per-router secret is a clean, silent Access-Reject with no application-level clue at all.
- Does the current FreeRADIUS config actually honor `require-message-authenticator`? If not, that's a new failure mode this template just introduced, present only on freshly-provisioned routers.

### 8.4 Credential exposure — flag now, don't defer

This template embeds a live WireGuard client private key and a live RADIUS shared secret in plaintext — and by design, that secret is common to *every* router built from this script, so a leak from any one router's config compromises RADIUS trust for the whole fleet, not just one company. Rotate both. Move to per-router-generated secrets/keys injected at provisioning time (the way the original template's per-router URL token already did it), not one literal baked into a shared script.

---

## 9. Revised way forward (supersedes §7's ordering)

1. **Today — stop trusting domain for tenant identity anywhere it's currently used.** Audit the company-resolution path (device lookup, session creation, credential resolution) for any reference to the Host header / portal domain, and remove it as a tenant signal. Resolution must be keyed exclusively off device identity (VPN IP or WireGuard peer public key) against the DB.
2. **Today — reconcile the device registry across both VPN generations** before building the `router_company_assignment` effective-dated table from §7/P1, or that table inherits the same staleness on day one.
3. **Today — per-router RADIUS secrets, not one shared literal.** Same fail-closed, no-shared-default principle already applied to M-Pesa credentials, extended to AAA.
4. **This week — §6 (`HotspotRadiusService` rewrite), §7's P0–P4, and V59** — unchanged, still the right next layer once tenant identity itself is trustworthy.
5. **Rotate the WireGuard key and RADIUS secret exposed in this template.**

---

## 10. StackOverflow AI Assist content — evaluated and translated to RouterOS

The pasted answer correctly diagnoses the *class* of bug ("auth succeeds at one layer, the traffic-path/gateway state doesn't actually flip for that client") but is written for a Linux box running `iptables`/`conntrack`, or `coova-chilli`. Nothing in this stack runs that — the MikroTik **is** the gateway, and it exposes its own command set. The commands don't transfer literally; the underlying principle does, and it points at a real gap.

**One thing to rule out first, so it isn't chased as a red herring:** the SO answer stresses handling the OS's `generate_204`-style captive-detection probes (`clients1.google.com`, `connectivitycheck.gstatic.com`, `captive.apple.com`, `www.msftconnecttest.com`). The walled garden in `ai_studio_code.txt` (lines 128–146, now fully reviewed) has none of these listed explicitly — **that's normal for MikroTik**, not a gap: RouterOS's hotspot intercepts *any* unauthenticated HTTP request at the redirect layer directly, it doesn't need per-host allowlisting to answer probes correctly pre-auth. So this specific SO recommendation doesn't apply here as written.

**What does translate, and matters:** the SO answer's core claim — auth can succeed while the actual forwarding/NAT/queue state for that client never gets created — maps directly onto something you already have hard evidence for. `debug_session.pdf` logged RouterOS itself reporting `failed to add queue <hotspot-...>: invalid rate limit` when `Mikrotik-Rate-Limit` was the literal string `"string"`. That confirms the mechanism exists on this hardware: **a `radreply` value can cause RADIUS to still return Access-Accept while the MikroTik-side dynamic queue silently fails to create** — meaning the hotspot can show the client as authenticated (`/ip hotspot active print`) with zero actual throughput. `§6`'s `HotspotRadiusService` fix stops `"string"` reaching that value, but the same *class* of failure has a second, independent trigger worth checking: **a stale queue or IP-binding left over from a previous attempt for the same MAC**, which would block a fresh queue from being created on retry even with a now-valid rate limit — RouterOS won't silently overwrite a colliding dynamic queue name, it errors.

### Gate 7 (new) — post-auth traffic path, distinct from AAA itself

This is a real, separate gate from Gates 3/4 (radcheck/radreply content) — Access-Accept can be entirely correct and the client can still have no internet if the queue/binding step that's supposed to follow it doesn't complete cleanly. It's the most likely explanation for "payment succeeded, still no internet" if §6's fix is already live but the *previous* failed attempts for the same test MAC left orphaned state behind.

### RouterOS-native diagnostics (run these, not the iptables/conntrack commands from the SO answer)

On the router itself, for the specific MAC under test, immediately after the next purchase attempt:

```
/ip hotspot active print              ; confirm R flag, and that uptime is actually counting up, not stuck at 0
/ip hotspot ip-binding print          ; confirm a binding exists for this MAC/IP and its type isn't "blocked"
/queue simple print                   ; confirm a dynamic queue exists for this MAC/IP — check for a stale
                                       ; duplicate from a prior attempt with the same name
/ip firewall connection print where src-address~"<client-ip>"   ; RouterOS's conntrack equivalent —
                                       ; confirms whether the client's traffic is actually reaching
                                       ; the forward chain and getting NAT'd, or is going nowhere
/log print where topics~"hotspot"     ; RouterOS's own hotspot subsystem log — this is where a queue
                                       ; creation failure (or any other post-auth provisioning error)
                                       ; actually surfaces, exactly like the debug_session.pdf capture
```

From the *client device itself*, before and after the purchase completes: `curl -I http://clients1.google.com/generate_204` (Android) or open `http://captive.apple.com/hotspot-detect.html` (iOS) in a browser tab — this is the one piece of the SO advice that transfers unmodified, and it's a genuinely useful client-side confirmation independent of anything on the router: if it still returns a redirect/200 after RADIUS shows Access-Accept, the client's OS itself hasn't re-probed yet (often fixed by a Wi-Fi toggle) rather than a server-side problem — versus a clean 204 with still-no-browsing, which points back at the queue/NAT layer above.

**Fold into §5's diagnostic:** add `/queue simple print` and `/ip firewall connection print` for the exact MAC to that list — between the `radcheck`/`radreply` check and the FreeRADIUS log tail, this is the missing link that tells you whether the failure is *at* RADIUS or *after* it.

---

## 11. Live evidence, Sep 24–25 — this changes the priority order

This batch moves several items from "plausible" to "confirmed, happening right now," and surfaces the single most urgent gap in the whole chain.

### 11.1 THE critical finding — `COMPLETED` payments have no matching radcheck/radreply rows at all

`trigger_payments` rows `86ec1305…` and `cc6b15bb…` (Sep 24, 20:48–20:50) both reached **`COMPLETED`** with real `mpesa_receipt` values (`UIOAC7SD8C`, `UIOAC7SJ5A`) and real voucher codes (`AF726A22`, `9F7A55C1`). Neither voucher, and neither of the two MACs from that session (`4A:AA:9E:1A:5D:1D`, `D8:D3:85:EA:1B:EE`), appears anywhere in `radcheck` or `radreply` — confirmed by your own note ("radreply lacks the latest updates") and by the visible tail of both tables containing only older test identities (`monad`, `Muchacho`, `254MANUAL`, `78:F2:38:8C:D1:BC`).

This is a **status/reality mismatch**, not a missing-config problem: the pipeline is marking transactions `COMPLETED` without radcheck/radreply ever being written. That's exactly what "voucher issued, app says connected, no internet" looks like from the outside — and it's a strictly earlier failure than anything in §10's Gate 7 (queue/NAT), because if the identity was never inserted into `radcheck` at all, FreeRADIUS would return `Access-Reject: user not found` before it ever gets near a queue.

**Leading hypothesis:** whatever calls `HotspotRadiusService.provisionHotspotSubscriber()` (or its live equivalent) is either (a) setting `status = COMPLETED` unconditionally, not gated on that call actually succeeding, or (b) the call is throwing — plausibly the exact `"No value specified for parameter 3"` crash `debug_session.pdf` already documented — and something upstream is catching it too broadly (log-and-continue) instead of flipping to `PAID_PROVISIONING_FAILED` the way §9's listener pattern requires. **The single highest-value thing to check right now:** open the method that sets `trigger_payments.status = COMPLETED` and confirm whether that assignment is inside the same try block as the RADIUS insert, and whether that insert's return value/exception is actually checked before the status write happens.

### 11.2 Confirmed, live: company resolution flip-flops for the same router within two minutes

Same customer, same `router_id = 38`, two purchases four minutes apart on Sep 24: `20:48:03 → company_id = CMP-BDK-001`, `20:50:06 → company_id = CMP-ADR-001`. This isn't stale data from one reprovisioning event anymore — it's **non-deterministic, flipping in real time between two real companies for the same physical device.** That's the exact symptom of two simultaneously-"current" ownership rows with no exclusivity constraint and no deterministic ordering on lookup (a `SELECT … LIMIT 1` with no `ORDER BY`, or a join returning multiple candidate rows). §7/P1's `router_company_assignment` table with a **partial unique index on `WHERE effective_end IS NULL`** isn't a hardening measure for later — it's the direct fix for something actively misattributing revenue between two real tenants right now, on every other purchase.

Also confirmed in the same data: `station_id` is still null on every one of these newer rows even though `company_id` and `router_id` now populate correctly. §7/P2's copy-forward fix landed partially, not fully — one field still missing.

### 11.3 Confirmed: duplicate-session race condition

`hotspot_session` ids **175 and 176** share the identical microsecond timestamp `2026-09-24 21:40:01.021332`, same phone (`254790721501`), two different MACs (`4A:AA:9E:1A:5D:1D`, `D8:D3:85:EA:1B:EE`), both left `PENDING` with no `mpesa_reference`. This is `Payment_Integration_analysis.pdf`'s "Race Condition" failure mode, now with a concrete timestamp-identical pair as proof — very likely a double-tap on "Pay" or a retried request that wasn't deduplicated. Ties directly to the `uq_trigger_payment_session_open` partial unique index already specified in `V36`.

### 11.4 New: the RADIUS client (`nas`) table has a wildcard entry sharing one secret across the entire fleet

The FreeRADIUS startup log shows exactly two NAS clients loaded from the `nas` SQL table: `192.168.88.1 (mikrotik)` and **`0.0.0.0 (default-mikrotik)`**. A `0.0.0.0` client entry matches *any* source address with one shared secret — meaning, right now, every router in the fleet, regardless of company, can authenticate to FreeRADIUS using the same secret. This is §8.4's "one shared secret" concern, except it's not a risk in a template file anymore — it's the live production RADIUS client configuration. (`192.168.88.1` is also worth a second look: that's MikroTik's factory-default LAN IP, present on nearly every unconfigured unit — almost certainly leftover test/default clutter rather than a real router identity, but harmless to clean up while you're in there.)

### 11.5 Open thread — possible write-path divergence between `hotspot_session` and `trigger_payments`

`hotspot_session` id `177` (05:53:31, Sep 25) carries a real `mpesa_reference` (`UIP388QTLG`) and a generated `voucher_code` (`C4E3E65A`) directly on the session row — but per your note, no matching `trigger_payments` row exists for this attempt at all. Before treating this as a fourth distinct bug: **confirm it's genuinely absent** with `SELECT * FROM trigger_payments WHERE datecreated BETWEEN '2026-09-25 05:52:00' AND '2026-09-25 05:55:00';` — if that really comes back empty, it means `hotspot_session` and `trigger_payments` can diverge (one holds settlement facts the other never recorded), which is a second, independent integrity gap on top of 11.1.

### 11.6 What would close the loop fastest

1. The method/class that sets `trigger_payments.status = COMPLETED` — paste it, or describe whether it's guarded by the RADIUS call's actual success.
2. Confirm §11.5 with the query above.
3. A FreeRADIUS log slice that actually spans an auth attempt (the pasted excerpt is only the `10:38:32` service **startup** — SQL driver load, NAS client load — no `Access-Request`/`Access-Accept`/`Access-Reject` line is in it yet). Grep the log around `10:39` for voucher `287DC10C` or its MAC.
4. Whatever "the only thing I have done" was, for the current voucher `287DC10C` attempt — the sentence cut off; that context would confirm whether §6/§9's fixes are live yet or this is still pre-fix behavior.

### 11.7 Revised priority order (supersedes §9)

1. **§11.1 — stop marking `COMPLETED` without a verified RADIUS write.** This is the one actively costing you paying customers on every attempt right now; the other items are correctness/integrity problems, this one is the direct cause of "voucher issued, no internet," today.
2. **§11.2 — `router_company_assignment` with the partial unique index.** No longer a hardening measure for later; it's live and flipping between two tenants.
3. **§11.3 — the `session_id` partial unique index from `V36`,** to close the confirmed duplicate-session race.
4. **§11.4 — remove the `0.0.0.0` wildcard NAS client; per-router secrets.**
5. **Everything already in §6/§7/§9/§10** — unchanged, still correct, now sequenced behind the above.

---

## 11. Critical new evidence (this turn)

### 11.1 `router_id = 38` resolved to two different companies, two minutes apart

```
20:48:03  checkout ws_CO_...874790721501  company=CMP-BDK-001  router_id=38  COMPLETED  voucher=AF726A22
20:50:06  checkout ws_CO_...194790721501  company=CMP-ADR-001  router_id=38  COMPLETED  voucher=9F7A55C1
```

Same phone, same `router_id`, two minutes apart, two different companies, **both marked COMPLETED**. This isn't "stale" data anymore — it's non-deterministic. The most likely mechanism: there are two conflicting rows for this physical device in whatever table drives company resolution, no uniqueness constraint stops that, and the resolver has no deterministic `ORDER BY` — so which row wins depends on Postgres's unordered scan order, which can genuinely differ call to call. This is a live, present-tense violation of the exact invariant the `multitenancy` workstream is already built around ("a station hosts MikroTik devices of a single company only") — it's real evidence worth citing when that migration gets prioritized, but it also can't wait for M3: a tenant resolver that flips mid-session means the wrong company's ledger, the wrong company's `payment_accounts` credential, and the wrong company's revenue attribution can all fire on any given request, unpredictably.

```sql
-- Find the table(s) actually driving this resolution
SELECT table_name, column_name FROM information_schema.columns
WHERE column_name IN ('company_id','device_id','router_id') ORDER BY table_name;

-- Then, once you've spotted it — confirm the duplicate directly
SELECT * FROM routers WHERE id = 38;   -- adjust table name to whatever the query above shows
```

### 11.2 `radcheck`/`radreply` have nothing at all for any recent automated purchase — not wrong values, no values

Every voucher/MAC from Sep 22 through this morning (`AF726A22`, `9F7A55C1`, `8176C116`, `C4E3E65A`, `C800BC01`, `7BAE3C5E`, `4A:AA:9E:1A:5D:1D`, `26:76:05:86:C8:34`, `D8:D3:85:EA:1B:EE`) is absent from both tables — confirmed by your own review of the full dumps. `78:F2:38:8C:D1:BC`'s rows are the `debug_session.pdf`-era manual entries, not anything from the automated pipeline.

This reframes Gate 3/4: the earlier diagnosis (wrong password, `"string"` literals) was about *bad values*. This is about *no values at all* — including for the two transactions above that are marked **COMPLETED**, which by your own state model should only happen *after* successful provisioning. Two distinct possibilities, and the DB alone can't tell them apart:

- `status = COMPLETED` is being set without actually gating on provisioning success (a status-integrity bug, independent of RADIUS), or
- the provisioning call runs and appears to succeed, but its writes don't persist (swallowed exception, transaction never committed, or a write against a different target than what's being queried)

**This is the one place logs matter more than SQL right now** — pull application logs for `ws_CO_24092026204803312790721501` and `ws_CO_24092026205006194790721501` specifically. Whichever of the two explanations is true, those two checkout IDs are marked COMPLETED with zero RADIUS footprint, which is the exact evidence needed to tell them apart.

### 11.3 A third failure class — money received, no payment row at all

`hotspot_session` id `177` (05:53:31, 2026-09-25, MAC `26:76:05:86:C8:34`) carries a real `mpesa_reference` (`UIP388QTLG`) — M-Pesa settled — but **no `trigger_payments` row exists for it anywhere.** That's distinct from `PAID_PROVISIONING_FAILED` (money in, provisioning crashed, row exists) — this is money in, and the central payment ledger row is missing entirely.

```sql
SELECT * FROM orphaned_mpesa_callbacks WHERE receipt_number = 'UIP388QTLG' OR raw_payload ILIKE '%UIP388QTLG%';
```

If it's there: the safety net is working as designed, and the fix is in the matching logic that's failing to link this callback to a session/order. If it's *not* there either: the orphan-catching mechanism itself has a gap, which is a more serious finding.

### 11.4 The FreeRADIUS log is a clean restart, not yet the evidence we need

It shows the service starting normally at 10:38:32 — SQL module loads, connects to `ibsdb`, loads exactly two NAS clients via `generate_sql_clients` (`mikrotik`@`192.168.88.1` and a `default-mikrotik`@`0.0.0.0` catch-all). No `Access-Request` for any test MAC appears in this excerpt — it proves the service came up healthy, nothing about what happened to a specific auth attempt. Pull the log window around 21:46–21:50 on the 24th and this morning's ~10:39 test specifically — that's where an actual `Access-Accept`/`Access-Reject` line (or its absence, meaning MikroTik never even sent the request) would show up. Minor and unrelated: the repeated "no actual collation version" warning is harmless Postgres noise after a restore/upgrade — `ALTER DATABASE ibsdb REFRESH COLLATION VERSION;` silences it if it's cluttering the log you're trying to read live.

### 11.5 Your message cut off

It ends mid-sentence at "The only thing I have done is this:" — whatever followed didn't come through. That's likely the single most decisive input missing right now (it would explain 11.2 directly) — please resend it.

---

## 12. Sharpened priority, given this evidence (supersedes §9's ordering)

1. **Confirm and fix the duplicate device→company mapping for `router_id = 38`** (§11.1) — a non-deterministic tenant resolver undermines everything downstream, including which `payment_accounts` credential and which ledger a transaction lands on.
2. **Pull application logs for the two COMPLETED-but-RADIUS-empty checkouts** (§11.2) — settles whether `COMPLETED` is ungated or provisioning is silently failing; nothing else in this list can be sequenced correctly until that's known.
3. **Check `orphaned_mpesa_callbacks` for `UIP388QTLG`** (§11.3).
4. **Get the actual FreeRADIUS auth-attempt log lines**, not just the restart (§11.4).
5. Then §6 (`HotspotRadiusService` rewrite) and §7/§9's P0–P4 — unchanged, now backed by harder evidence than when they were first proposed.

---

## 13. New evidence (this turn) — the voucher subsystem itself

Progress noted: payment and initiation are reported as sorted. This batch of evidence isolates a *second, largely independent* set of gaps in the voucher layer — present whether a voucher comes from a purchase or from manual admin generation.

### 13.1 The "You're connected" modal fires on the wrong signal

The voucher `C4E3E65A` shown as fully connected at 05:53 (Image 4) is the exact same voucher as `hotspot_session` id `177` from §11.3 — the transaction with a real M-Pesa receipt but **no `trigger_payments` row at all**. The app showed success anyway. That confirms the success modal isn't gated on any real confirmation of network authorization — it fires as soon as the initial purchase/session-creation call returns, independent of whether RADIUS ever actually accepted the device.

This isn't a new design problem — it's a regression against an already-agreed design. `Reepair_plan.pdf` (the very first document in this engagement) specified exactly the right behavior: poll the public `GET /api/v1/hotspot/vouchers/{code}` endpoint at a bounded interval and only render "Connected" once the polled status reaches `ACTIVE`, with `PENDING` shown as "Enter your M-Pesa PIN" in the meantime. That endpoint exists today (Image 8, confirmed live in Swagger) — the frontend just isn't using it as the gate for the success state.

### 13.2 `/vouchers/activate` exists and is documented — the frontend has a stub instead of calling it

Five minutes after the false-positive "connected" modal, the same voucher was retried via the portal's **Activate Voucher** tab and returned: *"Voucher activation is temporarily unavailable (backend route pending)"* (Image 3). But `POST /api/v1/hotspot/vouchers/activate` — `{voucherCode, macAddress, clientIp}` — is a real, already-built, documented endpoint (Image 12). The backend is ahead of the frontend here: this is a pure wiring gap, not a missing feature. The frontend's hardcoded "pending" message needs to be replaced with an actual call to that endpoint, reading MAC/IP from the MikroTik redirect parameters the same way the purchase flow already does.

### 13.3 Manual voucher generation: prefix/code-length are UI-only — the backend contract has nowhere to put them

The admin "Generate Vouchers" screen (Image 1) collects **Code length** and **Prefix**, with a stated business rule ("ambiguous characters I L O 0 1 are stripped from prefixes and never used in codes"). But `POST /api/v1/hotspot/vouchers/create`'s actual request schema (Image 11) is:

```json
{ "packageId": 0, "count": 0, "stationId": "string", "companyId": "string", "voucherType": "string" }
```

No `prefix`, no `codeLength` field anywhere. Whatever the admin types into those two UI fields has nowhere to go — it's either dropped client-side before the request is sent, or sent and silently ignored by Jackson's default unknown-property handling. This is the exact, confirmed mechanism behind "naming of a voucher by manual generation has not been achieved" — it's not a bug in generation logic, it's a missing contract. Fix: add `prefix` and `codeLength` to the request DTO, and have the generation service apply the same ambiguous-character-stripping rule the UI already advertises.

### 13.4 Minor: `created`/`redeemed` show `—` for purchase-originated vouchers in the finance list

`C4E3E65A` and `BF136D82` (Image 2) both show `—` under **Created** despite `hotspot_session.created_at` being populated for both underlying rows (confirmed in earlier queries). Likely the voucher-list projection only populates `created`/`redeemed` from fields set by the manual-mint path, not from the purchase-flow session's own timestamp. Lower priority than 13.1–13.3, but worth a look in the same pass since it's the same list endpoint.

---

## 14. Concrete fixes, and one diagnostic that separates the two remaining problem layers

1. **Wire the Activate Voucher button to the real endpoint.** `POST /api/v1/hotspot/vouchers/activate` already exists — stop short-circuiting it with a hardcoded message.
2. **Gate "Connected" on polled voucher status, not on the purchase response.** This restores the behavior `Reepair_plan.pdf` already specified — poll `GET /api/v1/hotspot/vouchers/{code}` until `ACTIVE` (or a terminal failure state) before showing success.
3. **Add `prefix` and `codeLength` to the manual voucher-create request DTO**, and apply the ambiguous-character rule server-side, matching what the UI already promises.
4. **Fix the `created`/`redeemed` mapping** for purchase-originated vouchers in the finance list projection.

**The one test worth running before anything else:** once #1 is wired, try activating a voucher that was generated *manually* (via Generate Vouchers, not a purchase) on a test MAC. That isolates the two remaining problem layers cleanly:

- If manual activation **still** produces no internet → confirms §11.2 (nothing reaching `radcheck`/`radreply` for current transactions) is the dominant blocker, independent of anything in this section, and the voucher-layer fixes above are necessary but not sufficient on their own.
- If manual activation **does** produce internet → the voucher/frontend gaps in §13 were the primary blocker for that path, and the purchase-flow's remaining failures are specifically about what happens *between* payment success and voucher activation being triggered automatically (worth then checking whether the automatic post-payment flow actually calls the same activation path, or a different, still-broken one).

Either outcome is informative — this is the cleanest available way to tell "voucher plumbing" and "RADIUS provisioning" apart in one test rather than guessing at both simultaneously.