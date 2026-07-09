package com.ikonex.ibs_api.systemsetup.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SystemUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idxno")
    private Long idxno;

    @Column(name = "username", nullable = false, unique = true, length = 50)
    private String username;

    @Column(name = "userid", nullable = false, length = 20)
    private String userId;

    @Column(name = "password", nullable = false, columnDefinition = "TEXT")
    private String password;

    @Column(name = "role", nullable = false, length = 20)
    private String role;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "isactive")
    private Boolean isactive = true;

    @Column(name = "fname", nullable = false, length = 50)
    private String fname;

    @Column(name = "middle_name", length = 50)
    private String middleName;

    @Column(name = "other_name", length = 50)
    private String otherName;

    @Column(name = "full_name", insertable = false, updatable = false)
    private String fullName;

    @Column(name = "email", unique = true, length = 100)
    private String email;

    @Column(name = "phone_number", unique = true, length = 20)
    private String phoneNumber;

    @Column(name = "can_login")
    private Boolean canLogin;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "failed_login_attempts")
    private Integer failedLoginAttempts = 0;

    @Column(name = "account_locked")
    private Boolean accountLocked = false;

    @Column(name = "last_login_at")
    private LocalDateTime lastLoginAt;
}
