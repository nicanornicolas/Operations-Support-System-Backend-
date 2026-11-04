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
| **Paybill** | M-Pesa → Lipa na M-Pesa → Pay Bill → Business no. = company paybill, Account no. = `BDK0069`, Amount = package price | at once if M-Pesa's live notification (C2B) is registered for the paybill (section 5); otherwise at the next hourly reconciliation |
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

### What is left for staff

These are **not** renewed automatically. They appear in **Payments → Reconciliation** as needing review:

| Case | Why |
|---|---|
| Unknown account number (typo) | no account to renew |
| Paid to another company's paybill | the money did not go to the customer's provider |
| Less than the package price | not enough for a period |
| The account has no package yet | nothing to renew |
| The company has only a **till** (Buy Goods) | a till takes no account number; such customers renew through the page or a staff prompt |

Staff resolve these by recording a manual payment, or by assigning a package first.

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

Without this step, paybill payments by account number still renew customers, but only when the **hourly reconciliation** (Daraja Pull) picks them up. Whether the Pull returns the account number the customer typed has not yet been checked against a live Safaricom reply; confirm it with the first real payment (section 6).

To renew within seconds, Safaricom must send each paybill payment to our server as it happens. That is C2B: we tell Safaricom, once per paybill, the two addresses to call.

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
- `ResponseType` `Completed` means a payment still goes through if our server cannot be reached; it is then settled by the hourly reconciliation.
- A paybill shared by several companies (Beesmart's 1279645) is registered once. Each payment renews the account whose number was typed, provided that account's company has the paybill among its payment accounts.

Register a paybill only after the backend with these addresses is deployed: until then the addresses answer "not found".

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

What the hourly reconciliation did with paybill payments by account number:
```sql
SELECT reconciliation_date, receipt_no, amount, outcome, resolution_notes FROM mpesa_reconciliation_entry WHERE outcome IN ('AUTO_RENEWED', 'UNMATCHED_IN_IBS') AND reconciliation_date > current_date - 7 ORDER BY reconciliation_date DESC;
```

FreeRADIUS must enforce the expiry date (it already does for hotspot). On the server, this should print one or more lines:
```
sudo grep -n "expiration" /etc/freeradius/3.0/sites-enabled/default
```
