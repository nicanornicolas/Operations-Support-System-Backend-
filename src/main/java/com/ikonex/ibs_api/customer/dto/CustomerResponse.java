package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class CustomerResponse {
// this inserts to the users table: 30-04-2026
    /** Customer id used by the PPPoE package and payment endpoints; null for a customer with no PPPoE account. */
    private String customerId;
    /** PPPoE account state (ACTIVE / SUSPENDED / PENDING); null when the customer has no PPPoE account. */
    private String pppoeAccountStatus;
    private Long userIdxno;
    private String username;
    private String firstname;
    private String lname;
    private String fullName;
    private String email;
    private String phoneNumber;
    private String role;
    private Boolean isActive;
    private Boolean canLogin;
    private LocalDateTime createdAt;

    //this inserts into the subscribers table: 30-04-2026
    private Long subscriberIdxno;
    private String acno;
    private String packageName;
    private String custtype;
    private Boolean isSubActive;

    /** PPPoE account number the customer pays the paybill to and renews with (e.g. BDK0069). */
    private String accountNumber;

    /** Start of the current PPPoE subscription; empty for other customers. */
    private LocalDateTime startDate;
    private LocalDateTime expiryDate;
    private LocalDateTime lastActiveDate;

    private String stationId;
    private String companyId;
}