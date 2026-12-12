# RADIUS Integration and Orchestration Fixes Report
## Audit Remediation Log

This document details the configuration fixes applied to the repository. These changes resolve container routing mismatches, enable secure database exposure for host-network containers, activate the correct application profile, and automate FreeRADIUS table migrations.

All fixes were executed **without altering the core application logic**.

---

## 1. Summary of Applied Fixes

| Issue Spotted | Fix Done | Why? | Where (File & Lines) |
|---|---|---|---|
| **NGINX Port Mapping Mismatch** | Changed port mapping from `"30:30"` to `"30:80"`. | The Nginx server configuration listens on port `80` inside the container. Mapping port 30 to 30 caused connection timeouts as nothing listened on port 30 inside Nginx. | [docker-compose.yml](file:///home/nyererenicolas/Desktop/internet-billing-systemb/docker-compose.yml#L83-L84) |
| **API Database Connection Failure** | Added `ports: - "5432:5432"` exposure to the PostgreSQL service. | The `ibs-api` service runs in `network_mode: "host"` and connects to the database on `localhost:5432`. The `db` container was isolated inside the docker default bridge network, making it unreachable to host-network applications. Exposing 5432 resolves this. | [docker-compose.yml](file:///home/nyererenicolas/Desktop/internet-billing-systemb/docker-compose.yml#L51-L58) |
| **Nginx `localhost` Loopback Failure** | Changed `proxy_pass` host to `host.docker.internal` and added `extra_hosts` to Nginx in `docker-compose.yml`. | Nginx runs in a bridge network where `localhost` resolves to the Nginx container itself (where no API is listening). Using `host.docker.internal` allows the bridge container to resolve and proxy traffic to port `8381` on the host system. | [nginx/nginx.conf](file:///home/nyererenicolas/Desktop/internet-billing-systemb/nginx/nginx.conf#L5)<br>[docker-compose.yml](file:///home/nyererenicolas/Desktop/internet-billing-systemb/docker-compose.yml#L84-L86) |
| **Dev Active Profile in Production Setup** | Switched `SPRING_PROFILES_ACTIVE` from `dev` to `prod` in Compose. | The default compose environment was deploying the `dev` profile. This forced WireGuard configuration into a mock mode and bypassed real tunnel allocations and interface configurations. Switching to `prod` ensures full operational readiness. | [docker-compose.yml](file:///home/nyererenicolas/Desktop/internet-billing-systemb/docker-compose.yml#L34) |
| **Missing FreeRADIUS SQL Schema** | Created a Flyway migration script containing the RADIUS schema. | The repository lacked database definition scripts for the standard FreeRADIUS PostgreSQL backend tables (`radcheck`, `radreply`, etc.) and the log table. This caused startup crashes and runtime SQL exception failures during voucher creation. | [V4__radius_schema.sql](file:///home/nyererenicolas/Desktop/internet-billing-systemb/src/main/resources/db/migration/V4__radius_schema.sql) |

---

## 2. Configuration Code Diffs

### 2.1. Nginx Reverse Proxy Config
File: [nginx.conf](file:///home/nyererenicolas/Desktop/internet-billing-systemb/nginx/nginx.conf)
```diff
 server {
     listen 80 default_server;
     server_name 184.168.21.114 _;
     location / {
-        proxy_pass http://localhost:8381;
+        proxy_pass http://host.docker.internal:8381;
         proxy_set_header Host $host;
         proxy_set_header X-Real-IP $remote_addr;
```

### 2.2. Docker Compose Orchestration File
File: [docker-compose.yml](file:///home/nyererenicolas/Desktop/internet-billing-systemb/docker-compose.yml)
```diff
   ibs-api:
     build: .
     container_name: ibs-api
     network_mode: "host"   
     environment:
-      - SPRING_PROFILES_ACTIVE=dev
+      - SPRING_PROFILES_ACTIVE=prod
       - SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/ibsdb  
       - SPRING_DATASOURCE_USERNAME=ibsuser
@@ -50,6 +50,8 @@
   db:
     image: postgres:16-alpine
     container_name: ibs-postgres
+    ports:
+      - "5432:5432"
     environment:
       - POSTGRES_DB=ibsdb
       - POSTGRES_USER=ibsuser
@@ -79,7 +81,9 @@
     image: nginx:alpine
     container_name: ibs-nginx
     ports:
-      - "30:30"
+      - "30:80"
+    extra_hosts:
+      - "host.docker.internal:host-gateway"
     volumes:
       - ./nginx/nginx.conf:/etc/nginx/conf.d/default.conf
```

### 2.3. FreeRADIUS & Log Schema Migration
File: [V4__radius_schema.sql](file:///home/nyererenicolas/Desktop/internet-billing-systemb/src/main/resources/db/migration/V4__radius_schema.sql) *(New File)*
* Creates `radcheck` (credentials lookup).
* Creates `radreply` (RADIUS client speed limits and timeouts).
* Creates `radacct` (billing duration and session data).
* Creates `radpostauth` (authentication history logging).
* Creates `pppoe_radius_logs` (Spring Boot active logging).

---

## 3. Verification and Execution Steps

To launch the patched environment and verify that all systems are operational:

1. **Build and Package the Application**:
   Ensure Maven compiles the jar package with the new Flyway migration script included:
   ```bash
   ./mvnw clean package -DskipTests
   ```

2. **Deploy the Container Infrastructure**:
   Rebuild and start all services in daemon mode:
   ```bash
   docker-compose down
   docker-compose up -d --build
   ```

3. **Verify Port Mappings**:
   Confirm that Nginx is answering on host port 30 and the database is accessible on port 5432:
   ```bash
   # Check active TCP ports
   ss -tlnp | grep -E "30|5432|8381"
   ```

4. **Verify Flyway Migration execution**:
   Check the PostgreSQL database logs or inspect the tables to ensure that the RADIUS schema was migrated successfully:
   ```bash
   docker exec -it ibs-postgres psql -U ibsuser -d ibsdb -c "\dt"
   ```
   *Expected Output should contain: `radcheck`, `radreply`, `radacct`, `radpostauth`, and `pppoe_radius_logs` alongside other application tables.*
