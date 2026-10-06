package com.ikonex.ibs_api.systemsetup.controller;

import io.swagger.v3.oas.annotations.Hidden;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Compatibility redirects for the retired /api/v1/system/users routes. */
@Deprecated
@com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Accounts of investors and administrators belong to no company; staff accounts are checked per record by SystemUserService")
@RestController
@RequestMapping("/api/v1/system/users")
@Hidden
@RequiresPermission(menu = "SYSTEM_USERS")
public class SystemUserController {
    private static final String CANONICAL = "/api/system-users";

    @GetMapping("/staff")
    public ResponseEntity<Void> staff() { return redirect(CANONICAL); }

    @PutMapping("/{id}")
    public ResponseEntity<Void> update(@PathVariable Long id) { return redirect(CANONICAL + "/" + id); }

    @PutMapping("/{id}/role")
    public ResponseEntity<Void> role(@PathVariable Long id) { return redirect(CANONICAL + "/" + id + "/role"); }

    private static ResponseEntity<Void> redirect(String target) {
        return ResponseEntity.status(HttpStatus.PERMANENT_REDIRECT)
                .header("Deprecation", "@1790985600")
                .header(HttpHeaders.LINK, "<" + target + ">; rel=\"canonical\"")
                .header(HttpHeaders.LOCATION, target)
                .build();
    }
}
