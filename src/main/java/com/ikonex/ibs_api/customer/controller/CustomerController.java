package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.customer.service.CustomerService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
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
    private final com.ikonex.ibs_api.systemsetup.service.AuditLogService auditLogService;

 
    @Operation(summary = "Create PPPoE customer")
    @RequiresPermission(menu = "CUSTOMERS")
    @PostMapping
    public ResponseEntity<ApiResponse<CustomerResponse>> create(@Valid @RequestBody CustomerRequest request) {

        return ResponseFactory.created("Customer created successfully (PPPoE + RADIUS)",customerService.create(request)
        );
    }

  
    @Operation(summary = "Get all customers (paginated, newest first; optional active, type and search filters)")
    @RequiresPermission(menu = "CUSTOMERS_ALL")
    @GetMapping
    public ResponseEntity<ApiResponse<Page<CustomerResponse>>> getAll(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Boolean isActive,
            @RequestParam(required = false) String custtype,
            @RequestParam(required = false) String search) {

        return ResponseFactory.success(
                "Customers retrieved",
                customerService.getAll(page, size, isActive, custtype, search)
        );
    }

   
    @Operation(summary = "Get customer by ID")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{idxno}")
    public ResponseEntity<ApiResponse<CustomerResponse>> getById(@PathVariable Long idxno)
    {
        return ResponseFactory.success(
                "Customer retrieved",
                customerService.getById(idxno)
        );
    }

   
    @Operation(summary = "Update customer (details / password / package)")
    @RequiresPermission(menu = "CUSTOMERS")
    @PutMapping("/{idxno}")
    public ResponseEntity<ApiResponse<CustomerResponse>> update(@PathVariable Long idxno,@Valid @RequestBody CustomerRequest request)
    {
        return ResponseFactory.success(
                "Customer updated successfully",
                customerService.update(idxno, request)
        );
    }

    
    @Operation(summary = "Renew subscription (extend expiry)")
    @RequiresPermission(menu = "CUSTOMERS")
    @PatchMapping("/{idxno}/renew")
    public ResponseEntity<ApiResponse<CustomerResponse>> renew(@PathVariable Long idxno,@RequestParam Integer duration,@RequestParam String unit)
    {
        return ResponseFactory.success("Subscription renewed successfully",customerService.renew(idxno, duration, unit)
        );
    }

  
    @Operation(summary = "Change PPPoE password")
    @RequiresPermission(menu = "CUSTOMERS")
    @PatchMapping("/{idxno}/change-password")
    public ResponseEntity<ApiResponse<String>> changePassword(@PathVariable Long idxno,@RequestParam String newPassword) {
        customerService.changePassword(idxno, newPassword);
        return ResponseFactory.success("Password updated successfully (RADIUS synced)","OK");
    }

    @Operation(summary = "Show a customer's PPPoE login",
            description = "Username and current password, read from RADIUS. Company admin and management only, after "
                    + "re-entering their own password (X-Step-Up-Token); every view is audit-logged.")
    @RequiresPermission(menu = "CUSTOMERS", action = com.ikonex.ibs_api.security.permission.Action.EDIT)
    @com.ikonex.ibs_api.security.stepup.RequireStepUp
    @GetMapping("/{idxno}/pppoe-password")
    public ResponseEntity<ApiResponse<CustomerService.PppoeCredentials>> revealPppoePassword(@PathVariable Long idxno) {
        CustomerService.PppoeCredentials credentials = customerService.revealPppoeCredentials(idxno);
        auditLogService.log(
                com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername(),
                com.ikonex.ibs_api.common.audit.AuditModules.CUSTOMER,
                "PPPOE_PASSWORD_VIEWED",
                com.ikonex.ibs_api.common.audit.AuditModules.Action.GET,
                "Viewed the PPPoE password of customer " + idxno + " (login " + credentials.username() + ")",
                "/api/v1/customers/" + idxno + "/pppoe-password",
                true);
        // a password must never be kept by a browser or proxy cache
        return ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(ResponseFactory.success("PPPoE login", credentials).getBody());
    }

    @Operation(summary = "Change PPPoE username", description = "Renames the customer, their PPPoE account and RADIUS login together; the customer's router must dial the new name.")
    @RequiresPermission(menu = "CUSTOMERS", action = com.ikonex.ibs_api.security.permission.Action.EDIT)
    @PatchMapping("/{idxno}/pppoe-username")
    public ResponseEntity<ApiResponse<CustomerResponse>> changePppoeUsername(@PathVariable Long idxno,
                                                                             @RequestBody java.util.Map<String, String> body) {
        CustomerResponse response = customerService.changePppoeUsername(idxno, body == null ? null : body.get("username"));
        return ResponseFactory.success("PPPoE username changed", response);
    }

  
    @Operation(summary = "Delete customer")
    @RequiresPermission(menu = "CUSTOMERS")
    @DeleteMapping("/{idxno}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long idxno)
    {
        customerService.delete(idxno);

        return ResponseFactory.success("Customer deleted successfully",null);
    }

 
    @Operation(summary = "Toggle customer active status")
    @RequiresPermission(menu = "CUSTOMERS")
    @PatchMapping("/{idxno}/toggle-active")
    public ResponseEntity<ApiResponse<CustomerResponse>> toggleActive(@PathVariable Long idxno)
    {
        return ResponseFactory.success("Status updated",customerService.toggleActive(idxno));
    }
}