# Investors: statements, payments and messages

A guide for platform administrators (SYSADMIN) who look after investors: what the system sends
investors on its own each month, where their statements (invoices) are, how payments are
recorded, and how to write to one investor or to all the investors of a company.

Setting an investor up (register, agreements, routers, login) is in the Platform Admin How-To
Manual. This guide starts once an investor has an agreement and a login.

## The month at a glance

The system runs the investor's month by itself. You step in only for payments made outside the
portal and for anything you want to tell investors.

| When | What happens | Who is told |
| --- | --- | --- |
| 1st, 01:00 | A month-end statement is made for each agreement, for the month that just ended. It is the investor's invoice: the fee, due day and suspension day. | The investor gets the **Statement ready** email: the figures and where to download the PDF. |
| 1st, 08:00 (and each morning until 3 days before the due day) | The fee reminder for a new statement. | The investor: text and email. |
| 3 days before the due day | Reminder. | The investor: text and email. |
| Due day (the 10th unless the company's terms say otherwise) | Reminder. | The investor: text and email. |
| The day before suspension | Last reminder. | The investor; the company's admins too while suspension is switched on. |
| Suspension day (the 15th unless the company's terms say otherwise) | New purchases on the investor's routers stop, **only while suspension is switched on**. | The investor, while suspended. |
| Any time | The investor pays with **Pay now** on their page; the payment is recorded by itself. | — |

A statement with no fee (nothing was credited, or the rates are zero) is still made and emailed,
and says "Nothing is due".

The fee is worked out the same way on the live investor page and on the statement: the
agreement's percentage of hotspot and TV revenue credited to the investor, plus its amount per
PPPoE customer who paid in the month. A statement never changes after it is issued.

## Statements as invoices (PDF)

Each statement can be downloaded as a PDF invoice. It shows:

- who is billed (the investor) and under which agreement and company;
- the revenue credited to the investor in the month, router by router (hotspot and TV, PPPoE,
  PPPoE customers who paid);
- the fee and how it was worked out, the total due;
- the due day, the suspension day, and how to pay (quote the statement number).

**Where to download it**

| Who | Where |
| --- | --- |
| SYSADMIN | Finance › Investors › click the investor's row › Agreements › the agreement's **Month-end statements** › **PDF**. |
| Company admin | The same page, for their own company's agreements only. |
| Investor | Their Money flow page › Agreements › **Month-end statements** › **PDF**. |

The PDF is never attached to an email. The investor signs in to download it, so an invoice is
never left in an inbox for someone else to open. If an investor asks you to email it, download it
yourself and send it from your own mailbox.

**Statements for a month on request.** Finance › Investors › **Month-end statements** › choose a
month that has ended. Use this when the 1st-of-the-month run was missed. An agreement that
already has a statement for the month is skipped, never billed twice.

## The investor list: who owes what

Finance › Investors lists every investor (or those of the company selected in the top bar) with
the system fee **Charged** by all their statements, what they have **Paid**, what is
**Outstanding**, their standing and the next due day. The totals above the table add these up
and count the investors overdue or suspended.

**Show** above the totals picks the figures:

- **All months: what is owed now** (the default): everything charged and paid so far, as above.
- **A statement month** (for example "October 2026 statement"; only months with statements are
  offered): a **Revenue** column appears with what the investor's routers took in that month and
  the paying PPPoE customers counted, and Charged, Paid and Outstanding become that month's
  charge, the part of it payments have covered and what is left of it. The standing and due day
  are that month's.

Payments are not tied to a month: each one settles the oldest unpaid month first. So in a month
view, a payment counts toward that month only once every earlier month is paid. An investor with
no statement for the month shows **No statement**; a statement with nothing to charge shows
**Nothing charged**. Routers is always today's count, and the invoice always asks for everything
owed now, whichever month is shown. The chosen month is in the address (`?month=2026-10`), so
the view can be bookmarked or shared.

Clicking a row opens the investor's page. The **⋮** menu at the end of the row has:

| Action | What it does |
| --- | --- |
| View details | The investor's page: the month's money, routers, agreements, statements, messages. |
| Manage agreements and routers | The set-up sheet: agreements, routers, company links, logins. |
| Invoice: M-Pesa prompt or paybill | See below. Only while something is owed. |
| Message | Email and/or text to this investor. |
| Edit details | Name, contact, notes, status (Active or Retired). |
| Delete | Only an investor with no history; anything else is refused with the reason (retire it instead). |

A company admin sees the list for their own company with View details and Manage agreements and
routers only.

## Invoicing

**⋮ › Invoice: M-Pesa prompt or paybill** shows each agreement that owes, with two ways to ask
for the money:

1. **Send M-Pesa prompt.** An STK push for what is owed goes to the investor's phone on record
   (change the number or amount if needed). The investor enters their M-Pesa PIN and the payment
   is recorded by itself; the window shows the answer.
2. **Send paybill invoice.** An email and/or text (tick below) telling the investor what they
   owe, by when, and exactly what to enter: M-Pesa paybill and account = the agreement code (or
   the till, or the bank account, depending on the account the fee is paid into). With several
   agreements owing, **Invoice all** sends one invoice for all of them.

A paybill invoice is kept on the investor's page under **Messages sent**. A payment made that way
appears in the paybill register as a system-fee receipt and must be recorded by hand (next
section), quoting its M-Pesa code.

The investor sees the same figures on their own page under **Your invoices**, with **Pay with
M-Pesa prompt** and the account to pay straight into.

## Payments

Payments settle the oldest unpaid statement first. The investor's standing (Paid up, Due,
Overdue, Suspended) is refreshed every night at 00:20.

| The investor paid by | What you do |
| --- | --- |
| An M-Pesa prompt: **Pay with M-Pesa prompt** on their page, or one you sent from the invoice window | Nothing: it is recorded by itself. |
| M-Pesa straight to the paybill, bank transfer, cash | Finance › Investors › **System fees** › the agreement › **Record payment**: amount, method, reference (the M-Pesa or bank reference). |
| A payment was recorded by mistake | The fee register is append-only: a line is never edited or deleted. There is no screen for a correcting entry yet; ask the developers to add an adjustment for that agreement. |

The account investors pay into is chosen at the bottom of Finance › Investors (**Account the
system fee is paid into**).

## Writing to investors

Only a SYSADMIN can write to investors.

**One investor.** Finance › Investors › click the investor's row › **Message investor**.

**Every investor of a company.** Choose the company in the top bar › Finance › Investors ›
**Message investors**. Every active investor linked to that company receives it.

In the message window:

1. Tick **Email**, **Text message (SMS)**, or both.
2. For email, write a subject.
3. Write the message. For a text you may write a shorter version; left empty, the start of the
   message is texted (up to 480 characters; more than 160 is sent as several SMS).
4. **Send.** The window lists each investor with the emails and texts queued, and why anyone
   could not be reached ("no email address on record", "no phone number on record").

**Who receives it.** Email goes to the investor's active logins and to the email on the investor
record; texts to the phone numbers of the same. Fix a missing address in System Users (the login)
or Finance › Investors › ⋮ › Edit details (the investor record).

**Whose SMS account pays for the texts.** The company selected in the top bar. With **All
companies** selected, the company of the investor's agreement. Texts need that company's SMS
account to have credit.

**History.** Every message is kept. You see it on the investor's page under **Messages sent**:
who sent it, when, how many emails and texts were queued and under which company. The investor
sees the same messages under **Messages from the platform** on their own page.

Investors cannot switch off messages from the platform. They can switch off the **Statement
ready** email and the other alerts under their name › **My alerts**.

## What each side sees

| | Investor | SYSADMIN | Company admin |
| --- | --- | --- | --- |
| The month's money flow, routers, agreements | Their own | Any investor (all companies, or the one selected) | Investors linked to their company, their company's part only |
| Statement PDFs | Their own | Any | Their company's |
| Pay now | Yes | — | — |
| Record a payment | — | Yes | — |
| Write to investors | — | Yes | — |
| Messages sent / received | Received, on their page | Sent, on the investor's page | — |

## When something does not arrive

| Symptom | Check |
| --- | --- |
| No email at all | Email is switched on for the platform (NotifyHub). The login has a real address. The investor did not switch off the alert in My alerts (messages from the platform cannot be switched off). |
| No text message | SMS is switched on and the sending company's SMS account has credit. The login or investor record has a phone number. The message window says "no phone number on record" when it has none. |
| The investor says the statement is wrong | Open the investor's page for that month: "Credited to …" and the statement come from the same figures. A router assigned late credits only from its "owned from" date; months already billed are never changed. |
| The investor cannot open the PDF | They must be signed in with their own login; a statement of another investor answers "not found". |
| A message window says "Choose a company in the top bar" | **Message investors** writes to one company's investors: choose the company first. |
