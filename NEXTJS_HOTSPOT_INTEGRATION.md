# Next.js hotspot purchase integration

The captive portal must use `POST /api/v1/hotspot/initiate`; do not use the
generic `/api/v1/payments/trigger` endpoint for device-bound Wi-Fi purchases.

Read MikroTik redirect values (`mac`, `clientMac`, `ip` and `identity`, according
to the deployed portal template) and send them unchanged with the chosen package:

```ts
await fetch(`${process.env.NEXT_PUBLIC_IBS_API_URL}/api/v1/hotspot/initiate`, {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ packageId, phone, paymentMode: "mpesa", macAddress, clientMac, clientIp, routerIdentity }),
});
```

`routerIdentity` is required on multi-router deployments. Every ZTP router
hands out the same `10.5.50.0/24` hotspot subnet, so `clientIp` cannot tell
routers apart; the backend identifies the router (and therefore the tenant and
where to auto-login) by its RouterOS identity. Add it to the router's
`login.html` redirect alongside the existing parameters:

```
https://<portal>/hotspot?mac=$(mac)&ip=$(ip)&identity=$(identity)&...
```

Without it, `/initiate` returns 503 whenever more than one active router
could be serving the client.

Disable duplicate submits. Store the returned `sessionId` and `voucherCode` in
`sessionStorage`, then poll `GET /api/v1/hotspot/vouchers/{voucherCode}` every
five seconds for up to two minutes. Show `PENDING` as an M-Pesa PIN prompt,
`ACTIVE` as connected with voucher/expiry, and `FAILED` as a retryable payment
failure. For a paid provisioning issue, retain the session reference and tell
the customer not to pay again; only an authorized operator may call the retry
provision endpoint.

Never expose callback tokens, M-Pesa credentials, or administrator endpoints
to browser code. Configure only `NEXT_PUBLIC_IBS_API_URL` in the client and
allow the portal origin through backend CORS.
