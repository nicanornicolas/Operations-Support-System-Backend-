package com.ikonex.ibs_api.paymentintegration.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "triger_payments")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TriggerPayment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(columnDefinition = "SERIAL")
    private Integer idxno;

    @Column(name = "package_id")
    private Integer packageId;

    @Column(name = "package_uuid")
    private java.util.UUID packageUuid;

    @Column(name = "datecreated")
    private LocalDateTime datecreated;

    @Column(name = "paymentmode", length = 50)
    private String paymentmode;

    @Column(name = "customer_number", length = 100)
    private String customerNumber;

    @Column(name = "issuccessfull")
    private Boolean issuccessfull;

    @Column(name = "voucher_code", length = 20)
    private String voucherCode;

    @Column(name = "checkout_request_id", length = 100)
    private String checkoutRequestId;


    @PrePersist
    public void prePersist() {
        if (datecreated == null) datecreated = LocalDateTime.now();
        if (issuccessfull == null) issuccessfull = false;
    }
}












































/*
package com.ikonex.ibs_api.paymentintegration.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "triger_payments")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TriggerPayment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(columnDefinition = "SERIAL")
    private Integer idxno;

    @Column(name = "package_id")
    private Integer packageId;

    @Column(name = "datecreated")
    private LocalDateTime datecreated;

    @Column(name = "paymentmode", length = 50)
    private String paymentmode;

    @Column(name = "customer_number", length = 100)
    private String customerNumber;

    @Column(name = "issuccessfull")
    private Boolean issuccessfull;

    @PrePersist
    public void prePersist() {
        if (datecreated == null) datecreated = LocalDateTime.now();
        if (issuccessfull == null) issuccessfull = false;
    }
}
*/