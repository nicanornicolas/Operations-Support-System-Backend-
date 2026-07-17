# Smart TV MAC Authentication Bypass

## API flow

1. Register a headless device with `POST /api/v1/customer-devices` using `customerIdxno`, `macAddress`, and `deviceName`.
2. The service validates and uppercases `XX:XX:XX:XX:XX:XX` MAC addresses before saving `customer_devices`.
3. The service checks the linked customer is active and has an unexpired active PPPoE subscription.
4. The service writes FreeRADIUS rows in the same transaction:
   - `radcheck`: `Cleartext-Password := <MAC>`
   - `radreply`: `Mikrotik-Rate-Limit := <Download>M/<Upload>M`
5. If the RADIUS write fails, the database registration rolls back.

## FreeRADIUS MAB configuration

No files under `radius/` were changed. To enable MAB on the NAS, configure MikroTik or the access layer to send the device MAC as both `User-Name` and `User-Password` in `XX:XX:XX:XX:XX:XX` format. FreeRADIUS must authenticate against SQL `radcheck` and return SQL `radreply` attributes.

Expected RADIUS rows for `AC:BB:CC:DD:EE:FF` on a `10M/5M` package:

```sql
INSERT INTO radcheck (username, attribute, op, value)
VALUES ('AC:BB:CC:DD:EE:FF', 'Cleartext-Password', ':=', 'AC:BB:CC:DD:EE:FF');

INSERT INTO radreply (username, attribute, op, value)
VALUES ('AC:BB:CC:DD:EE:FF', 'Mikrotik-Rate-Limit', ':=', '10M/5M');
```

## Verification checklist

- Registering a valid MAC creates one `customer_devices` row and matching `radcheck`/`radreply` rows.
- Registering `02:xx:xx:xx:xx:xx` returns a locally administered MAC warning.
- Registering the same MAC twice returns a conflict.
- Removing a device deletes both RADIUS rows before deleting `customer_devices`.
- Expired or inactive subscriptions disable the device and remove RADIUS rows during billing sync.
- Existing PPPoE and Hotspot authentication endpoints remain unchanged.
