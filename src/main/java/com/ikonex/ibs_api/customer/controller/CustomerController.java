package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.customer.service.CustomerService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class CustomerController {

    private final CustomerService customerService;

    // ─────────────────────────────────────────
    // CREATE
    // ─────────────────────────────────────────
    @Operation(summary = "Create PPPoE customer")
    @PostMapping
    public ResponseEntity<ApiResponse<CustomerResponse>> create(
            @Valid @RequestBody CustomerRequest request) {

        return ResponseFactory.created(
                "Customer created successfully (PPPoE + RADIUS)",
                customerService.create(request)
        );
    }

    // ─────────────────────────────────────────
    // GET ALL
    // ─────────────────────────────────────────
    @Operation(summary = "Get all customers (paginated)")
    @GetMapping
    public ResponseEntity<ApiResponse<Page<CustomerResponse>>> getAll(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        return ResponseFactory.success(
                "Customers retrieved",
                customerService.getAll(page, size)
        );
    }

    // ─────────────────────────────────────────
    // GET ONE
    // ─────────────────────────────────────────
    @Operation(summary = "Get customer by ID")
    @GetMapping("/{idxno}")
    public ResponseEntity<ApiResponse<CustomerResponse>> getById(
            @PathVariable Long idxno) {

        return ResponseFactory.success(
                "Customer retrieved",
                customerService.getById(idxno)
        );
    }

    // ─────────────────────────────────────────
    // UPDATE (general)
    // ─────────────────────────────────────────
    @Operation(summary = "Update customer (details / password / package)")
    @PutMapping("/{idxno}")
    public ResponseEntity<ApiResponse<CustomerResponse>> update(
            @PathVariable Long idxno,
            @Valid @RequestBody CustomerRequest request) {

        return ResponseFactory.success(
                "Customer updated successfully",
                customerService.update(idxno, request)
        );
    }

    // ─────────────────────────────────────────
    // 🔥 RENEW SUBSCRIPTION (IMPORTANT)
    // ─────────────────────────────────────────
    @Operation(summary = "Renew subscription (extend expiry)")
    @PatchMapping("/{idxno}/renew")
    public ResponseEntity<ApiResponse<CustomerResponse>> renew(
            @PathVariable Long idxno,
            @RequestParam Integer duration,
            @RequestParam String unit) {

        return ResponseFactory.success(
                "Subscription renewed successfully",
                customerService.renew(idxno, duration, unit)
        );
    }

    // ─────────────────────────────────────────
    // 🔥 CHANGE PASSWORD (PPPoE)
    // ─────────────────────────────────────────
    @Operation(summary = "Change PPPoE password")
    @PatchMapping("/{idxno}/change-password")
    public ResponseEntity<ApiResponse<String>> changePassword(
            @PathVariable Long idxno,
            @RequestParam String newPassword) {

        customerService.changePassword(idxno, newPassword);

        return ResponseFactory.success(
                "Password updated successfully (RADIUS synced)",
                "OK"
        );
    }

    // ─────────────────────────────────────────
    // DELETE
    // ─────────────────────────────────────────
    @Operation(summary = "Delete customer")
    @DeleteMapping("/{idxno}")
    public ResponseEntity<ApiResponse<Void>> delete(
            @PathVariable Long idxno) {

        customerService.delete(idxno);

        return ResponseFactory.success(
                "Customer deleted successfully",
                null
        );
    }

    // ─────────────────────────────────────────
    // TOGGLE ACTIVE
    // ─────────────────────────────────────────
    @Operation(summary = "Toggle customer active status")
    @PatchMapping("/{idxno}/toggle-active")
    public ResponseEntity<ApiResponse<CustomerResponse>> toggleActive(
            @PathVariable Long idxno) {

        return ResponseFactory.success(
                "Status updated",
                customerService.toggleActive(idxno)
        );
    }
}