package com.ikonex.ibs_api.customer.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "customers")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "customers_seq")
    @SequenceGenerator(name = "customers_seq", sequenceName = "customers_idxno_seq", allocationSize = 1)
    private Long idxno;

    @Column(name = "customer_id", unique = true, nullable = false, updatable = false)
    private UUID customerId;

    @Column(nullable = false, unique = true, length = 50)
    private String username;

    @Column(nullable = false)
    private String password;

    @Column(nullable = false, length = 50)
    private String firstname;

    @Column(nullable = false, length = 50)
    private String lname;

    @Column(insertable = false, updatable = false, length = 150)
    private String fullName;         

    @Column(unique = true, length = 100)
    private String email;

    @Column(name = "phone_number", unique = true, length = 20)
    private String phoneNumber;

    @Column(name = "is_active")
    private Boolean isActive = true;

    @Column(name = "datecreated")
    private LocalDateTime dateCreated = LocalDateTime.now();

    @Column(length = 100)
    private String acno;

    @Column(length = 50)
    private String accesspoint;

    @Column(nullable = false)
    private String ip;

    @Column(name = "package", nullable = false)
    private String packageName;

    @Column(nullable = false, length = 50)
    private String custtype;

    @Column(name = "issub_active")
    private Boolean isSubActive = true;

    @Column(name = "can_login")
    private Boolean canLogin = true;

    @Column(nullable = false, length = 20)
    private String role;

    @Column(name = "lastactivedate")
    private LocalDateTime lastActiveDate = LocalDateTime.now();

    @Column(name = "role_id", length = 50)
    private String roleId;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;
}