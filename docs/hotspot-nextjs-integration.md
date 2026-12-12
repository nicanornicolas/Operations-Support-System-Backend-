# Next.js captive-portal integration

Use the MAC-aware hotspot API for every browser-initiated Wi-Fi purchase. Do
not use `/api/v1/payments/trigger`: it is a generic STK endpoint and cannot
bind payment to a captive-portal device.

## Initiate one purchase

Read `mac`, `clientMac`, and `ip` (or the deployment-specific equivalents)
from MikroTik's captive-portal redirect URL. Preserve them through package
selection; browser APIs cannot reliably obtain a Wi-Fi MAC address.

```ts
export type HotspotSession = {
  sessionId: number;
  voucherCode: string;
  sessionStatus: "PENDING" | "ACTIVE" | "FAILED";
  packageName: string;
  amountPaid: string;
  expiresAt?: string;
};

export async function initiateHotspotPurchase(input: {
  packageId: number;
  phone: string;
  macAddress?: string;
  clientMac?: string;
  clientIp?: string;
}): Promise<HotspotSession> {
  const response = await fetch(`${process.env.NEXT_PUBLIC_IBS_API_URL}/api/v1/hotspot/initiate`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ ...input, paymentMode: "mpesa" }),
  });
  const body = await response.json();
  if (!response.ok || !body.success) throw new Error(body.message ?? "Unable to start payment");
  return body.data;
}
```

Disable the purchase button until this request resolves. Store the returned
`sessionId` and `voucherCode` in `sessionStorage`, not in a callback URL or a
server log. The voucher is allocated before STK collection but only becomes
usable when its session is `ACTIVE`.

## Poll payment state

While the returned session is `PENDING`, poll the public voucher-status route
every five seconds, for at most two minutes. Stop polling for `ACTIVE` or any
terminal failure, and provide a manual “check again” action rather than
automatically creating another STK push.

```ts
export async function getVoucherStatus(voucherCode: string): Promise<HotspotSession> {
  const response = await fetch(
    `${process.env.NEXT_PUBLIC_IBS_API_URL}/api/v1/hotspot/vouchers/${encodeURIComponent(voucherCode)}`,
    { cache: "no-store" },
  );
  const body = await response.json();
  if (!response.ok || !body.success) throw new Error(body.message ?? "Unable to check payment");
  return body.data;
}
```

Display `PENDING` as “Enter your M-Pesa PIN”, `ACTIVE` as “Connected” with the
voucher and expiry, and `FAILED` as a failed payment that may be retried by the
customer. If support reports a paid-but-unprovisioned payment, keep the
session/voucher visible and tell the customer not to pay again; an authorized
operator uses the backend retry-provision endpoint.

Never put M-Pesa credentials, callback authentication tokens, or the
operator-only retry endpoint in browser code. Configure the API base URL via
`NEXT_PUBLIC_IBS_API_URL` and ensure the backend CORS allow-list contains the
portal origin.
