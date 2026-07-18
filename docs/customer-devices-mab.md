# Smart TV MAC Authentication Bypass

## API version

All customer-device APIs created for MAB are versioned under `/api/v1/customer-devices` and require a bearer token with one of these roles: `ADMIN`, `CUSTOMER`, `SYSADMIN`, or legacy role code `01`.

## Endpoints

### Register device

`POST /api/v1/customer-devices`

Request body:

```json
{
  "customerIdxno": 11,
  "macAddress": "ac:bb:cc:dd:ee:ff",
  "deviceName": "Living Room TV"
}
```

Success response: `201 Created`

```json
{
  "status": 201,
  "success": true,
  "message": "Customer device registered successfully",
  "data": {
    "idxno": 99,
    "customerIdxno": 11,
    "macAddress": "AC:BB:CC:DD:EE:FF",
    "deviceName": "Living Room TV",
    "status": "ACTIVE",
    "createdAt": "2026-07-17T10:00:00",
    "updatedAt": "2026-07-17T10:00:00",
    "locallyAdministeredMac": false,
    "macWarning": null
  },
  "timestamp": "2026-07-17T10:00:00"
}
```

Validation and business errors:

- `400 Bad Request`: invalid MAC format, inactive customer, missing active PPPoE subscription, or missing package speeds.
- `404 Not Found`: customer, PPPoE mapping, or active subscription package was not found.
- `409 Conflict`: MAC address is already registered.

### List customer devices

`GET /api/v1/customer-devices/customer/{customerIdxno}`

Success response: `200 OK`

```json
{
  "status": 200,
  "success": true,
  "message": "Customer devices fetched successfully",
  "data": [
    {
      "idxno": 99,
      "customerIdxno": 11,
      "macAddress": "02:BB:CC:DD:EE:FF",
      "deviceName": "Console",
      "status": "ACTIVE",
      "createdAt": "2026-07-17T10:00:00",
      "updatedAt": "2026-07-17T10:00:00",
      "locallyAdministeredMac": true,
      "macWarning": "This MAC address is locally administered and may be randomized. Use the device hardware MAC for reliable MAB."
    }
  ],
  "timestamp": "2026-07-17T10:00:00"
}
```

Errors:

- `404 Not Found`: customer was not found.

### Delete customer device

`DELETE /api/v1/customer-devices/{deviceIdxno}`

Success response: `200 OK`

```json
{
  "status": 200,
  "success": true,
  "message": "Customer device deleted successfully",
  "data": null,
  "timestamp": "2026-07-17T10:00:00"
}
```

Errors:

- `404 Not Found`: customer device was not found.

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
