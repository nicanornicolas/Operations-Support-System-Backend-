# PPPoE customer account numbers

How a PPPoE customer's account number is made, where staff find it, and how a customer uses it to pay and renew without help. Applies from branch `feat/pppoe-self-renewal` (backend) and `feat/pppoe-self-renewal` (frontend).

## 1. What an account number is

Every PPPoE account has one short account number, for example **`BDK0069`**. The customer uses it in two places:

- as the **"Account Number"** when paying the company's M-Pesa **paybill**;
- on the **Renew my internet** page, `https://<your site>/renew/BDK0069`.

It is not the username (which can contain spaces and change) and not the house number (`ACNO`).

### How it is made

`company letters` + `customer number`, at least four digits:

| Company code | Customer number | Account number |
|---|---|---|
| `CMP-BDK-001` | 69 | `BDK0069` |
| `CMP-ADR-001` | 1204 | `ADR1204` |
| `CMP-BDK-001` | 12345 | `BDK12345` |

- The **company letters** are the middle part of the company code (`CMP-BDK-001` → `BDK`). A code of another shape gives its first three letters or digits.
- The **customer number** is the customer's record number. It is unique across every company, so two companies never get the same account number, even when they share a paybill.
- A customer with a **second PPPoE account** gets a letter on the second one: `BDK0069B`.

### Rules

- **Stable.** It is set once and never changes, not even when the customer's username is changed.
- **Unique** across all companies.
- **Forgiving when typed.** `bdk 0069`, `BDK-0069` and `BDK0069` are the same number.
- At most 12 characters, which fits M-Pesa's account-number field.

### When it is given

| How the account is made | When it gets its number |
|---|---|
| **New customer** form (with a serving router) | when the customer is saved |
| Bulk client import | when the account is imported |
| Accounts that existed before this feature | by migration `V2026110341`, at deploy |

### Where staff see it

- **Customer page**, in the header: `M-PESA ACCOUNT: BDK0069`.
- **PPPoE Clients** list, column **Account no.**

## 2. How a customer renews on their own

A subscription's **expiry date is the day service stops, at midnight at its start**. A subscription "to 14 Nov" gives service through 13 Nov.

The customer can renew three ways. All three end in the same renewal.

| Way | What the customer does | When they are reconnected |
|---|---|---|
| **Paybill** | M-Pesa → Lipa na M-Pesa → Pay Bill → Business no. = company paybill, Account no. = `BDK0069`, Amount = package price | at once if M-Pesa's live notification (C2B) is registered for the paybill (section 5); otherwise at the next hourly reconciliation, once Safaricom's statement (Pull) returns data for the paybill (it does not yet, see section 5) |
| **Renew my internet** page | opens `/renew/BDK0069` on any phone (mobile data works while their line is off), enters the M-Pesa number, enters the PIN on the prompt | as soon as M-Pesa confirms, usually seconds |
| **Staff prompt** | staff press Request M-Pesa payment on PPPoE Clients | as soon as M-Pesa confirms |

### What a payment does

When a payment for `BDK0069` arrives:

1. It is checked:
   - it went to a paybill that belongs to the account's company (a payment to another company's paybill does not count);
   - it is at least the package price;
   - its M-Pesa receipt has not been used before (a payment delivered twice is settled once).
2. It is booked in the ledger like any M-Pesa payment, with the customer, router and package.
3. The subscription is extended:
   - **from the old expiry** if it is still running, otherwise **from today**;
   - by **one package period per package price paid**: KES 3,000 on a KES 1,500 package gives two periods; at most 12 periods per payment;
   - if the subscription was **paused**, the days the pause kept come back first, then the paid period, and the pause ends.
4. The customer is reconnected:
   - account active, the refusal in RADIUS lifted;
   - the package's speed limit and the new expiry written to RADIUS;
   - their old session on the router dropped so the new one starts with the new plan.
5. A payment confirmation text goes to the payer (or to the customer's own number when M-Pesa hides the payer's).

### Every paybill payment is kept

Every payment Safaricom tells us about is stored before anything else happens, whether or not it renews anyone: from the live notification (C2B) and from the hourly statement (Pull). They are listed under **Finance → M-Pesa reconciliation → Paybill payments**, kept **90 days**, with one of these outcomes:

| Outcome | Meaning |
|---|---|
| **Renewed** | renewed the account typed (or the one staff gave it to) |
| **Already in IBS** | a payment IBS already holds, e.g. a hotspot or Renew-page prompt |
| **Needs review** | left for staff; the line says why (table below) |
| **Handled** | closed by staff without a renewal, with their note |
| **System fee** | a system fee payment into the paybill |

Who sees a line:

- a company sees the lines of its own paybill and the lines that renewed or belong to its customers;
- on a **shared paybill** (Beesmart's 1279645), a payment whose account number matches no account has no known owner. Only **system administrators** see it (on "All companies"), so the sharing companies never see each other's payments.

### Finding a customer's payment

A customer says "I paid": press **Ctrl + K** and type the M-Pesa code (`TKF1AB2CD3`), the account number (`BDK0069`) or the customer's phone number (`0712 345 678`). Paybill payments show under **Payments**; opening one goes to the Paybill payments list on that receipt. The same three searches work in the list's own search box.

Safaricom may hide the payer's number in the live notification: masked (`2547*****678`) or replaced by a code made from it. A phone search still finds those payments (it compares the same masked form or code); the list shows "Hidden by M-Pesa" when only the code came.

### What is left for staff

These are **not** renewed automatically. They appear under **Paybill payments** as **Needs review**:

| Case | Why |
|---|---|
| No account number typed | nothing to match |
| Unknown account number (typo), or an account of a company that does not receive payments on that paybill | no account to renew; a payment to another company's paybill did not go to the customer's provider |
| Less than the package price | not enough for a period |
| The account has no package yet | nothing to renew |
| The company has only a **till** (Buy Goods) | a till takes no account number; such customers renew through the page or a staff prompt |

Staff resolve them on the line itself:

- **Assign**: type the right account number. The account is renewed exactly as if the customer had typed it (booked, reconnected, confirmation text). The account's company must receive payments on the paybill the money went to. For an account without a package, assign a package first; a payment below the package price cannot be assigned.
- **Handled**: close the line with a note (refunded, recorded as a manual payment, not ours).

Admins, management and staff can open the list; staff see only the Paybill payments part of the page. Assign and Handled need **edit** on the M-Pesa reconciliation menu for the role (System → Roles).

## 3. Reminders

Sent by text at **09:00 Nairobi time**, at most once per subscription per day for each kind, and not while a subscription is paused:

| When | Example text |
|---|---|
| 3 days before service stops | `Bedak: your internet (Bronze Package) ends at midnight on 5 Nov. Renew: pay KES 1500 to Paybill 4328053, Account BDK0058, or open https://beesmartbedak.com/renew/BDK0058` |
| The day before | `Bedak: your internet (Bronze Package) ends tonight at midnight. Renew: pay KES 1500 to Paybill 4328053, Account BDK0059, or open https://beesmartbedak.com/renew/BDK0059` |
| The morning after it stopped | `Bedak: your internet (Bronze Package) stopped at midnight. To be back online at once: pay KES 1500 to Paybill 4328053, Account BDK0060, or open https://beesmartbedak.com/renew/BDK0060` |
| 3 days after it stopped | `Bedak: your internet has been off since 31 Oct. To reconnect: pay KES 1500 to Paybill 4328053, Account BDK0061, or open https://beesmartbedak.com/renew/BDK0061` |

For a company with only a till, the text gives the link without the paybill. The reminders need SMS switched on (`sms.enabled`) and `sms.pppoe-reminders.enabled` (on by default). The link uses `APP_PUBLIC_URL`.

## 4. The Renew my internet page

`/renew` asks for the account number; `/renew/BDK0069` shows the account. No sign-in.

- It shows the customer's name and phone **masked** (`S***** C.`, `07** *** 972`), the company, package, price and when service stops or stopped. Account numbers are easy to guess, so nothing more is shown.
- The customer enters the M-Pesa number to pay from (any number) and gets a prompt for **one period** at the package price.
- At most **3 prompts per account in 10 minutes**, and a request limit per visitor, so nobody can flood a customer's phone or list accounts.
- A package without a price cannot be paid on the page; set the price on the package.

## 5. Setting up a paybill for instant renewals (C2B)

Safaricom can tell us about a paybill payment two ways:

| | How |
|---|---|
| **C2B** (live notification) | Safaricom calls our server the moment a payment is made |
| **Pull** (statement) | our server asks Safaricom every hour for the paybill's payments |

### State on 7 Nov 2026

| Paybill | C2B | Pull | Nominated number | Still to do |
|---|---|---|---|---|
| 4327155 Adrinold | registered 7 Nov | **returns payments** since 08:43, after it was registered again with the number in `254…` form | 254720972096 | nothing |
| 4328053 Bedak | registered 7 Nov | `1001 No records found or Organization Name not available` | 254721836176 | register the Pull (below) |
| 1279645 Beesmart (shared) | registered 7 Nov | `1001 No records found or Organization Name not available` | 254711729812 | register the Pull (below) |

What the Adrinold case showed:

- `1001 "No records found or Organization Name not available"` means **the short code has no working Pull registration**, not "no payments". Adrinold's paybill answered it for days, then returned its payments from the moment it was registered with the nominated number written `254…`. Safaricom had refused the `07…` form (`Invalid NominatedNumber`) and answered `Shortcode already Registered!` to the `254…` form.
- The Pull returns payments only from that moment on (Adrinold's start at 08:43 on 7 Nov), never older ones.
- The nominated number must be the one Safaricom holds for the paybill; another number is refused the same way.
- C2B and the Pull do not depend on each other: C2B works on all three paybills.

### Registering the Pull for Bedak and Beesmart

1. Companies → the company → Paybills & Tills → **Replace credentials** on the paybill. Fill in **only** the nominated number (since 7 Nov the system writes it as `254…` itself); leave the key, secret and passkey fields empty.
   - Bedak, 4328053: `0721836176`
   - Beesmart, 1279645 (shared): `0711729812`, on any one of the sharing companies; the registration is per paybill.
2. Press **Register**. "Registered" or "already registered" are both fine; "Invalid NominatedNumber" means that is not the number Safaricom holds for the paybill: ask the paybill's owner which line is on its M-Pesa business account.
3. After the next payment, run the Pull query (below). Payments in the answer: done. Still `1001` an hour after a payment: email apisupport@safaricom.co.ke with the short code, the register answer and the query answer, and ask them to enable Pull Transactions for the short code on the production app.

Until the Pull works for a paybill, C2B is its only feed: a payment whose notification never arrives (our server down) is not seen by IBS.

Every address below is Safaricom's production address (`https://api.safaricom.co.ke`). The Postman examples use `https://sandbox.safaricom.co.ke` with test credentials; the paths are the same. **C2B "simulate" exists only in the sandbox**: in production, test with a real payment of KES 1.

### The two addresses

| | Address |
|---|---|
| Confirmation URL | `https://beesmartbedak.com/api/v1/payments/paybill/confirmation` |
| Validation URL | `https://beesmartbedak.com/api/v1/payments/paybill/validation` |

- **Host.** Use the same host as the STK prompt callback the server already gives Safaricom. On the server: `grep MPESA_CALLBACK_URL /home/ibsadmin/ibs-api/.env`. If it shows `https://api.beesmartbedak.com/...`, use `api.beesmartbedak.com` above instead. Both reach the API (`deploy/nginx/beesmartbedak.com.conf` sends every `/api/v1/` path on beesmartbedak.com to it).
- **No "mpesa" in the path.** Safaricom refuses C2B addresses containing M-Pesa, Safaricom, exe, cmd, sql or query, in any letter case. That is why these are `/payments/paybill/...`.
- Both addresses accept only Safaricom's servers or the `X-Callback-Auth-Token` header, like the payment callbacks.
- The validation address accepts every payment. Safaricom calls it only if "external validation" was switched on for the paybill; otherwise it calls only the confirmation address. Either is fine.

### Are C2B addresses already registered?

The Safaricom "Go Live" email lists the products the paybill may use and Safaricom's own addresses our app calls (token, STK push, register URL, transaction status, ...). It does **not** show whether C2B addresses were ever registered, or where they point. The STK prompt does not need registration (its callback address travels with every prompt), so a working STK setup says nothing about C2B.

Registering shows it: if the paybill already has C2B addresses, Safaricom refuses a new registration. Then ask Safaricom API support (apisupport@safaricom.co.ke) to remove the existing ones for that short code, and register again. **Before that, find out what the existing addresses are used for** (an older billing system, an accounting or bank integration, the other companies on a shared paybill): replacing them stops that system receiving payments.

### Registering one paybill

Run on any computer with internet access. It asks for the paybill's Daraja consumer key and secret (Daraja portal, the production app of that paybill) without showing them, and sends nothing else.

```bash
read -p "Paybill short code: " SHORTCODE
read -s -p "Consumer key: " KEY; echo
read -s -p "Consumer secret: " SECRET; echo
TOKEN=$(curl -s -u "$KEY:$SECRET" "https://api.safaricom.co.ke/oauth/v1/generate?grant_type=client_credentials" | python3 -c "import sys,json; print(json.load(sys.stdin)['access_token'])")
curl -s -X POST "https://api.safaricom.co.ke/mpesa/c2b/v2/registerurl" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "{\"ShortCode\":\"$SHORTCODE\",\"ResponseType\":\"Completed\",\"ConfirmationURL\":\"https://beesmartbedak.com/api/v1/payments/paybill/confirmation\",\"ValidationURL\":\"https://beesmartbedak.com/api/v1/payments/paybill/validation\"}"
echo
unset KEY SECRET TOKEN
```

- A reply with `"ResponseDescription":"Success"` means it is registered.
- Any other reply: keep it and nothing has changed. A reply saying the addresses already exist is the case above.
- `ResponseType` `Completed` means a payment still goes through if our server cannot be reached. Safaricom may not send that notification again, so the payment can then reach IBS only through the Pull, which returns nothing yet.
- A paybill shared by several companies (Beesmart's 1279645) is registered once. Each payment renews the account whose number was typed, provided that account's company has the paybill among its payment accounts.
- `v1` (`/mpesa/c2b/v1/registerurl`) takes the same body. Use `v2` as above. Safaricom is believed to send the payer's number masked in v1 and as a code made from it in v2; IBS handles both. The first real payment shows which (below).

Register a paybill only after the backend with these addresses is deployed: until then the addresses answer "not found".

### After registering: the first real payment

Pay KES 1 to the paybill with a known account number, then check, in this order:

1. **Paybill payments** shows the receipt within seconds, marked **C2B**, with the outcome **Renewed** (or **Needs review** with a reason).
2. The customer's page shows the renewal.
3. In pgAdmin, what Safaricom sent for the payer (masked, a code, or the number), for the record:
   ```sql
   SELECT receipt_no, msisdn, phone, bill_ref, raw_payload FROM paybill_transactions WHERE via_c2b ORDER BY created_at DESC LIMIT 5;
   ```

### The Pull

The Pull is registered from IBS: **Companies → Paybills & Tills**, the paybill's nominated phone number, **Register**. It asks Safaricom's `https://api.safaricom.co.ke/pulltransactions/v1/register` with `RequestType` `Pull` and our callback address. An "already registered" answer (`1001` there) is fine.

Every hour IBS asks `https://api.safaricom.co.ke/pulltransactions/v1/query` for the last day of the paybill's payments (a query may span at most 48 hours, and long answers come in pages, which IBS follows). Every answer is kept; to see the latest:

```sql
SELECT created_at, left(raw_payload::text, 300) AS reply_start FROM mpesa_transaction_status_audit WHERE status_source = 'PULL_TRANSACTIONS' ORDER BY created_at DESC LIMIT 20;
```

To ask Safaricom yourself (any computer; the key and secret are not shown):

```bash
read -p "Paybill short code: " SHORTCODE
read -s -p "Consumer key: " KEY; echo
read -s -p "Consumer secret: " SECRET; echo
TOKEN=$(curl -s -u "$KEY:$SECRET" "https://api.safaricom.co.ke/oauth/v1/generate?grant_type=client_credentials" | python3 -c "import sys,json; print(json.load(sys.stdin)['access_token'])")
START=$(date -d '-24 hours' '+%Y-%m-%d %H:%M:%S'); END=$(date '+%Y-%m-%d %H:%M:%S')
curl -s -X POST "https://api.safaricom.co.ke/pulltransactions/v1/query" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "{\"ShortCode\":\"$SHORTCODE\",\"StartDate\":\"$START\",\"EndDate\":\"$END\",\"OffSetValue\":\"0\"}"
echo
unset KEY SECRET TOKEN
```

`1001 "No records found or Organization Name not available"` for a paybill that did receive payments in that window means Safaricom has not switched the Pull on for that short code, or the Daraja app is not linked to the paybill's organisation for it. Send that reply, the short code and the app name to apisupport@safaricom.co.ke and ask them to enable Pull Transactions for the short code. A working reply looks like `{"ResponseCode":"1000","Response":[[{"transactionId":"...","trxDate":"...","msisdn":...,"billreference":"BDK0069","amount":"1500.0",...}]]}`; IBS reads that shape.

### Safaricom's production addresses

| Purpose | Address |
|---|---|
| Access token | `GET https://api.safaricom.co.ke/oauth/v1/generate?grant_type=client_credentials` (Basic auth: consumer key and secret) |
| C2B: register addresses | `POST https://api.safaricom.co.ke/mpesa/c2b/v2/registerurl` (or `/v1/`) |
| Pull: register / query | `POST https://api.safaricom.co.ke/pulltransactions/v1/register`, `.../pulltransactions/v1/query` |
| Prompt (STK) / its status | `POST https://api.safaricom.co.ke/mpesa/stkpush/v1/processrequest`, `.../mpesa/stkpushquery/v1/query` |
| Transaction status | `POST https://api.safaricom.co.ke/mpesa/transactionstatus/v1/query`: needs an initiator name and security credential issued for the paybill, which IBS does not hold; not usable yet |

The Postman collection's "Transaction Status" example carries a prompt-status body; the real call takes `Initiator`, `SecurityCredential`, `CommandID` `TransactionStatusQuery`, `TransactionID`, `PartyA`, `IdentifierType`, `ResultURL` and `QueueTimeOutURL`.

## 6. Checking that it works

Run each in pgAdmin on its own.

Account numbers given (every PPPoE account should have one):
```sql
SELECT count(*) FILTER (WHERE account_number IS NOT NULL) AS numbered, count(*) FILTER (WHERE account_number IS NULL) AS without_number FROM pppoe_accounts;
```

Payments renewed by account number in the last 7 days:
```sql
SELECT p.created_at, a.account_number, p.amount, p.mpesa_receipt, p.payment_channel, p.status FROM pppoe_payments p JOIN pppoe_accounts a ON a.id = p.account_id WHERE p.payment_channel = 'M-Pesa Paybill' AND p.created_at > now() - interval '7 days' ORDER BY p.created_at DESC;
```

Paybill payments still needing review (what staff see under Paybill payments):
```sql
SELECT created_at, receipt_no, short_code, amount, bill_ref, outcome_reason, tenant_id IS NULL AS system_admins_only FROM paybill_transactions WHERE outcome IN ('NEW', 'NEEDS_REVIEW') ORDER BY created_at DESC;
```

What the hourly reconciliation did with paybill payments by account number:
```sql
SELECT reconciliation_date, receipt_no, amount, outcome, resolution_notes FROM mpesa_reconciliation_entry WHERE outcome IN ('AUTO_RENEWED', 'UNMATCHED_IN_IBS') AND reconciliation_date > current_date - 7 ORDER BY reconciliation_date DESC;
```

FreeRADIUS must enforce the expiry date (it already does for hotspot). On the server, this should print one or more lines:
```
sudo grep -n "expiration" /etc/freeradius/3.0/sites-enabled/default
```
