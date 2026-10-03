package com.ikonex.ibs_api.customer.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "users")
@org.hibernate.annotations.SQLRestriction("deleted_at IS NULL")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomerUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idxno")
    private Long idxno;

    @Column(name = "username", nullable = false, unique = true, length = 50)
    private String username;

    @Column(name = "userid", nullable = false, length = 20)
    private String userid;

    @Column(name = "password", nullable = false, columnDefinition = "TEXT")
    private String password;

    @Column(name = "role", nullable = false, length = 20)
    @Builder.Default
    private String role = "05";

  
    @Column(name = "fname", nullable = false, length = 50)
    private String firstname;

    @Column(name = "middle_name", length = 50)
    private String middleName;

   
    @Column(name = "other_name", length = 50)
    private String otherName;

    @Column(name = "full_name", insertable = false, updatable = false, length = 200)
    private String fullName;

    @Column(name = "email", unique = true, length = 100)
    private String email;

    @Column(name = "phone_number", unique = true, length = 20)
    private String phoneNumber;

    @Column(name = "isactive")
    @Builder.Default
    private Boolean isActive = true;

    @Column(name = "created_at")
    @CreationTimestamp
    private LocalDateTime createdAt;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "can_login")
    @Builder.Default
    private Boolean canLogin = true;

    @Column(name = "failed_login_attempts")
    @Builder.Default
    private Integer failedLoginAttempts = 0;

    @Column(name = "account_locked")
    @Builder.Default
    private Boolean accountLocked = false;

    @Column(name = "last_login_at")
    private LocalDateTime lastLoginAt;

    @Column(name = "investor_id")
    private UUID investorId;

    @Column(name = "region_id")
    private Long regionId;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    public String getUserId() {
        return userid;
    }

    public String getUserid() {
        return userid;
    }

    public void setUserid(String userid) {
        this.userid = userid;
    }

    public void setUserId(String userId) {
        this.userid = userId;
    }

    public String getFname() {
        return firstname;
    }

    public void setFname(String fname) {
        this.firstname = fname;
    }

    public Boolean getIsactive() {
        return isActive;
    }

    public void setIsactive(Boolean isactive) {
        this.isActive = isactive;
    }

    public Boolean getIsActive() {
        return isActive;
    }

    public void setIsActive(Boolean isActive) {
        this.isActive = isActive;
    }
}
