# Why customers were not connected right after paying, and what we changed

*10 November 2026.*

## What customers saw

- The M-Pesa prompt was paid, but the phone stayed on **"Connected without internet"**. The
  **Sign in** prompt appeared only later, or the portal still showed the packages.
- On some phones the portal itself showed **"Application error: a client-side exception has
  occurred"**.
- Thinking the first payment had failed, many customers paid again. Some of those second
  packages were then cut off long before they should have ended.

The routers in the screenshots were online with working internet. The causes were in our
system and in how phones test a Wi-Fi network.

## The causes

| # | Cause | Effect |
|---|---|---|
| 1 | **Nothing told the phone it was online.** After payment our server signed the phone in on the router, but the portal only showed "active". Android re-tests a Wi-Fi network on its own schedule, sometimes minutes later. | "Connected without internet" stayed after payment; the customer could not tell it had worked. |
| 2 | **Waiting for Safaricom's callback.** The phone is connected only once Safaricom tells us the PIN was entered. That message can take many seconds, or never arrive; recovery then ran only every 2 minutes, for prompts older than 2 minutes. The portal also checked only every 5 seconds. | 2–4 minutes without internet on a slow callback. |
| 3 | **Signing in depended on our server reaching the router over the tunnel.** | When that link was slow or busy, the phone was not signed in at all. |
| 4 | **The end of one package cut off the next.** Every package bought on a phone shares that phone's sign-in. When the first package ended, the system deleted that shared sign-in and signed the phone off the router, even though a second, paid package was still running. | Customers who paid twice (see 1–3) lost their second package early: "voucher void while still in session". |
| 5 | **The portal needs a recent phone browser.** The portal is built with Next.js 16, which by default targets browsers from 2023 (Chrome 111 or newer). The Wi-Fi sign-in window uses the phone's built-in browser, which on many low-cost phones is older. | The "Application error" screen. *Most likely explanation; the change below records the real error so we can confirm it.* |
| 6 | Some phones' sign-in windows block storage, and the portal did not expect that. | A purchase could stop with an error on those phones. |

## What we changed

1. **The phone signs itself in on the router as soon as the payment is confirmed.** The portal
   opens the router's own sign-in address with the package code. The router shows **"You are
   logged in"**, and the phone re-tests the network at once and closes the sign-in window. This
   does not depend on our server reaching the router. The same happens after typing a voucher
   and after "Already paid?".
2. **We ask Safaricom instead of waiting.** While the portal is waiting, every check (now every
   2 seconds) asks Safaricom for the result once the prompt is 8 seconds old. A paid prompt is
   confirmed and the phone connected within seconds, even if the callback is late or lost.
3. **The portal shows progress:** "Confirming payment", a countdown, a progress bar and
   **"Do not pay again"**.
4. **Ending a package never cuts off another one.** A package that ends only removes what is
   its own. The phone keeps its sign-in while it has another paid package. Staff disconnects
   and pauses follow the same rule.
5. **Older phones.** The portal is now built for browsers from 2020 on. If it still fails, it
   shows **"Try again / Reload"** instead of a blank error page, and records the error and the
   phone's browser version on our server (`[PORTAL-ERROR]` in the frontend log).
6. Blocked storage no longer stops a purchase.
7. *(Fixed with this work.)* The purchase SMS with the code and the "Already paid?"
   instructions was never sent, because it was attached to a part of the system no purchase
   uses. It now goes out for every purchase.

## Still to confirm on site

- **Very old phones.** If the `[PORTAL-ERROR]` log shows phones older than 2020, the next step
  is a light portal page for them: a plain page with the packages, the M-Pesa prompt and
  "Already paid?". The styling library also expects recent browsers, so very old phones may
  show the page unstyled.
- **"Connected without internet" before any payment.** This appears when the router's free-access
  list (the walled garden) lets Google's connection test through. Android then does not see a
  login page to redirect to. Our router setup does not add Google, but routers configured by
  hand might. Check one router with `/ip hotspot walled-garden print` and
  `/ip hotspot walled-garden ip print`. Remove any entry matching `google` or `gstatic`.
