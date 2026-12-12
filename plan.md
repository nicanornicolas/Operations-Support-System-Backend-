> **Status (2026-09-04):** this is a historical design/architecture narrative. For the live, verified
> role-routing and end-to-end user-story regression, see **`NOC_USER_STORY_REGRESSION_ANALYSIS.md`**.
> The `GET /api/v1/payments/status/{checkoutRequestId}` reference below no longer exists (superseded by
> `/api/v1/payment-intents/{id}/progress`).

As a Network Software Architect, this pivot is a breath of fresh air. 

Going back and forth patching isolated symptoms or doing manual database inserts obscures the true goal: **Building a deterministic, automated user lifecycle where software and hardware operate as a single nervous system.**

No more manual database bypasses. Everything must be driven natively through the user flow:
$$\text{User Action} \longrightarrow \text{STK Push} \longrightarrow \text{M-Pesa Webhook} \longrightarrow \text{Automated AAA Provisioning} \longrightarrow \text{FreeRADIUS} \longrightarrow \text{MikroTik} \longrightarrow \text{Internet}$$

Let's dissect the exact APIs responsible for this flow, resolve the structural flaws identified in your audit document, and establish a surgical, non-destructive diagnostic procedure for MikroTik routers.

---

## 1. Architectural Audit: The 3 Root Causes of User-Flow Breakdown

The audit document you provided accurately identifies why paying customers experience connection failures. There are **three structural gaps** in the current Java codebase:

```
                                  [ SAFARICOM M-PESA ]
                                           │
                                           ▼
                     [ UNIFIED CALLBACK: /api/v1/payments/mpesa/callback ]
                                           │
                       ┌───────────────────┴───────────────────┐
                       ▼                                       ▼
        [ Look up in trigger_payments ]         [ Look up in pppoe_payments ]
                       │                                       │
                       ▼                                       ▼
         [ HOTSPOT PAYMENT DETECTED ]            [ PPPOE PAYMENT DETECTED ]
                       │                                       │
                       ▼                                       ▼
         HotspotRadiusService                    RadiusUserService
         • Provision Phone                       • Extend Subscription
         • Provision Voucher                     • Provision PPPoE NT-Hash
         • Provision MAC (Auto-Reconnect)        • Update Mikrotik-Rate-Limit
                       │                                       │
                       └───────────────────┬───────────────────┘
                                           ▼
                           [ FreeRADIUS PostgreSQL DB ]
                          (radcheck / radreply / radacct)
```

### Issue 1: Callback Endpoint Conflict (The Blocker)
* **The Problem:** M-Pesa is configured with **ONE** callback URL (`MPESA_CALLBACK_URL`), but the codebase previously had separate endpoints for PPPoE (`/api/v1/pppoe/payments/callback`) and Hotspot (`/api/v1/hotspot/payment/callback`).
* **The Impact:** If M-Pesa posts a Hotspot payment to the PPPoE callback endpoint, the code searches `pppoe_payments`, finds no matching `CheckoutRequestID`, throws an exception, and drops the payment. The customer is charged, but `radcheck` remains empty!
* **The Solution:** A **Unified Callback Handler** at `/api/v1/payments/mpesa/callback` that inspects incoming `CheckoutRequestID` against both payment tables and routes to the correct service dynamically.

### Issue 2: Hardcoded Request Parameters
* **The Problem:** `MpesaService.java` hardcodes `AccountReference` as `"IBS_WIFI"` and `TransactionDesc` as `"Hotspot Access Payment"` even for PPPoE renewals.
* **The Solution:** Dynamically inject `AccountReference` (e.g., `IBS_PPPOE_102` vs `IBS_HOTSPOT_5`) so Safaricom callbacks and audit logs clearly identify the product type.

### Issue 3: Disconnected AAA Provisioning
* **The Problem:** Payment callbacks update the payment status to `COMPLETED`, but fail to atomically create/update the RADIUS user records in `radcheck` and `radreply` within the same database transaction.
* **The Solution:** Atomic transaction boundaries: Payment status update $\rightarrow$ Subscription/Voucher calculation $\rightarrow$ RADIUS `radcheck`/`radreply` population (with `NT-Password` hashes, rate limits, and EAT local time expirations).

---

## 2. API Responsibility Matrix (User & Payment Flow)

Here are the exact APIs in `ibs-api` responsible for bringing a customer from payment to packet delivery:

| Phase | Endpoint / Service | Protocol | Responsibility |
| :--- | :--- | :--- | :--- |
| **1. Hotspot Payment Trigger** | `POST /api/v1/payments/trigger` | HTTP REST | Accepts phone, package ID, MAC, IP. Calls `MpesaService` and saves `PENDING` record in `trigger_payments` with `checkout_request_id`. |
| **2. PPPoE Payment Trigger** | `POST /api/v1/pppoe/payments/stk-push` | HTTP REST | Accepts customer ID, package ID. Saves `PENDING` record in `pppoe_payments` with `checkout_request_id`. |
| **3. Unified Webhook Callback** | `POST /api/v1/payments/mpesa/callback` | Webhook | Public endpoint called by Safaricom. Resolves `CheckoutRequestID`, updates status, and triggers AAA provisioning. |
| **4. Payment Status Polling** | `GET /api/v1/payments/status/{checkoutRequestId}` | HTTP REST | **⚠️ SUPERSEDED (2026-09-04):** this endpoint no longer exists in the codebase. The captive-portal polling UX is now served by `GET /api/v1/payment-intents/{id}/progress` (see `NOC_USER_STORY_REGRESSION_ANALYSIS.md` §6/D for the auth gating caveat). |
| **5. RADIUS Auth (PPPoE)** | FreeRADIUS $\rightarrow$ PostgreSQL (`radcheck`) | UDP 1812 / SQL | MikroTik sends MS-CHAPv2. FreeRADIUS checks `radcheck` (`NT-Password`), returns `Access-Accept` + `Mikrotik-Rate-Limit`. |
| **6. RADIUS Auth (Hotspot)** | FreeRADIUS $\rightarrow$ PostgreSQL (`radcheck`) | UDP 1812 / SQL | MikroTik sends CHAP/PAP or MAC. FreeRADIUS checks `radcheck` (Phone/Voucher/MAC), returns `Access-Accept`. |
| **7. Expiry & Disconnect** | `DisconnectScheduler` / `SessionExpiryScheduler` | RouterOS API / UDP 3799 | Runs every 5 mins. Finds expired accounts, calls `MikrotikService.disconnectUser()` over WireGuard to sever the active session. |

---

## 3. Code Implementation: The Unified Callback Router

Here is the exact production implementation for unifying payment callback routing in Spring Boot.

### 1. Unified Callback Service (`TriggerPaymentService.java`)

```java
package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackPayload;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class UnifiedPaymentCallbackService {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final HotspotRadiusService hotspotRadiusService;
    private final RadiusUserService radiusUserService;

    /**
     * UNIFIED CALLBACK HANDLER: Processes callbacks for BOTH Hotspot and PPPoE payments.
     */
    @Transactional
    public void processMpesaCallback(MpesaCallbackPayload payload) {
        String checkoutRequestId = payload.getBody().getStkCallback().getCheckoutRequestID();
        int resultCode = payload.getBody().getStkCallback().getResultCode();
        String resultDesc = payload.getBody().getStkCallback().getResultDesc();

        log.info("Processing Unified M-Pesa Callback for CheckoutRequestID: {}, ResultCode: {}", checkoutRequestId, resultCode);

        // 1. Check if this CheckoutRequestID belongs to a HOTSPOT Payment
        Optional<TriggerPayment> hotspotPaymentOpt = triggerPaymentRepository.findByCheckoutRequestId(checkoutRequestId);
        if (hotspotPaymentOpt.isPresent()) {
            handleHotspotCallback(hotspotPaymentOpt.get(), payload, resultCode, resultDesc);
            return;
        }

        // 2. Check if this CheckoutRequestID belongs to a PPPoE Payment
        Optional<PppoePayment> pppoePaymentOpt = pppoePaymentRepository.findByCheckoutRequestId(checkoutRequestId);
        if (pppoePaymentOpt.isPresent()) {
            handlePppoeCallback(pppoePaymentOpt.get(), payload, resultCode, resultDesc);
            return;
        }

        log.error("ORPHANED CALLBACK: No pending payment found in Hotspot or PPPoE tables for CheckoutID: {}", checkoutRequestId);
    }

    private void handleHotspotCallback(TriggerPayment payment, MpesaCallbackPayload payload, int resultCode, String resultDesc) {
        if (payment.isSuccessfull()) {
            log.warn("Duplicate Hotspot callback received for CheckoutID: {}. Ignoring.", payment.getCheckoutRequestId());
            return;
        }

        if (resultCode == 0) {
            String mpesaReceipt = extractReceipt(payload);
            payment.setSuccessfull(true);
            payment.setMpesaReceipt(mpesaReceipt);
            payment.setStatus("COMPLETED");
            triggerPaymentRepository.save(payment);

            log.info("Hotspot Payment COMPLETED. Receipt: {}. Provisioning RADIUS AAA...", mpesaReceipt);

            // Provision Phone, Voucher, and MAC in radcheck/radreply atomically
            hotspotRadiusService.provisionHotspotSubscriber(
                    payment.getCustomerNumber(),
                    payment.getMacAddress(),
                    payment.getVoucherCode(),
                    payment.getPackageDurationSeconds(),
                    payment.getPackageRateLimit()
            );
        } else {
            payment.setSuccessfull(false);
            payment.setStatus("FAILED: " + resultDesc);
            triggerPaymentRepository.save(payment);
            log.warn("Hotspot Payment FAILED for CheckoutID: {}. Reason: {}", payment.getCheckoutRequestId(), resultDesc);
        }
    }

    private void handlePppoeCallback(PppoePayment payment, MpesaCallbackPayload payload, int resultCode, String resultDesc) {
        if ("COMPLETED".equals(payment.getStatus())) {
            log.warn("Duplicate PPPoE callback received for CheckoutID: {}. Ignoring.", payment.getCheckoutRequestId());
            return;
        }

        if (resultCode == 0) {
            String mpesaReceipt = extractReceipt(payload);
            payment.setMpesaReceipt(mpesaReceipt);
            payment.setStatus("COMPLETED");
            pppoePaymentRepository.save(payment);

            log.info("PPPoE Payment COMPLETED. Receipt: {}. Extending PPPoE Subscription...", mpesaReceipt);

            // Extend PPPoE subscription and update NT-Hash in radcheck
            radiusUserService.renewPppoeSubscriptionAndRadius(payment.getPppoeAccount().getId(), payment.getPackageDurationDays());
        } else {
            payment.setStatus("FAILED: " + resultDesc);
            pppoePaymentRepository.save(payment);
            log.warn("PPPoE Payment FAILED for CheckoutID: {}. Reason: {}", payment.getCheckoutRequestId(), resultDesc);
        }
    }

    private String extractReceipt(MpesaCallbackPayload payload) {
        if (payload.getBody().getStkCallback().getCallbackMetadata() == null) return "UNKNOWN";
        return payload.getBody().getStkCallback().getCallbackMetadata().getItem().stream()
                .filter(item -> "MpesaReceiptNumber".equals(item.getName()))
                .map(item -> String.valueOf(item.getValue()))
                .findFirst()
                .orElse("UNKNOWN");
    }
}
```

---

