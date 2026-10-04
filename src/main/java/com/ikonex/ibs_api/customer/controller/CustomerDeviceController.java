package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.dto.CustomerDeviceRequest;
import com.ikonex.ibs_api.customer.dto.CustomerDeviceResponse;
import com.ikonex.ibs_api.customer.service.CustomerDeviceService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customer-devices")
@RequiredArgsConstructor
@RequiresPermission(menu = "CUSTOMERS")
@Tag(name = "Customer Devices", description = "v1 APIs for registering headless customer devices for MAC authentication bypass")
@SecurityRequirement(name = "bearerAuth")
public class CustomerDeviceController {

    private final CustomerDeviceService customerDeviceService;

    @PostMapping
    @Operation(
            summary = "Register customer device",
            description = "Creates a v1 customer device, normalizes its MAC address, validates active PPPoE billing, and writes matching FreeRADIUS radcheck/radreply rows.")
    @PreAuthorize("hasAnyRole('ADMIN', 'CUSTOMER', 'SYSADMIN', '01')")
    public ResponseEntity<ApiResponse<CustomerDeviceResponse>> registerDevice(
            @Valid @RequestBody CustomerDeviceRequest request) {
        CustomerDeviceResponse response = customerDeviceService.registerDevice(request);
        return ResponseFactory.created("Customer device registered successfully", response);
    }

    @GetMapping("/customer/{customerIdxno}")
    @Operation(
            summary = "List customer devices",
            description = "Returns the v1 registered devices for one customer, including locally administered MAC warnings when applicable.")
    @PreAuthorize("hasAnyRole('ADMIN', 'CUSTOMER', 'SYSADMIN', '01')")
    public ResponseEntity<ApiResponse<List<CustomerDeviceResponse>>> getCustomerDevices(@PathVariable Long customerIdxno) {
        List<CustomerDeviceResponse> responses = customerDeviceService.getCustomerDevices(customerIdxno);
        return ResponseFactory.success("Customer devices fetched successfully", responses);
    }

    @DeleteMapping("/{deviceIdxno}")
    @Operation(
            summary = "Delete customer device",
            description = "Deletes a v1 customer device and removes its FreeRADIUS radcheck/radreply rows.")
    @PreAuthorize("hasAnyRole('ADMIN', 'CUSTOMER', 'SYSADMIN', '01')")
    public ResponseEntity<ApiResponse<Void>> deleteDevice(@PathVariable Long deviceIdxno) {
        customerDeviceService.deleteDevice(deviceIdxno);
        return ResponseFactory.success("Customer device deleted successfully", null);
    }
}
