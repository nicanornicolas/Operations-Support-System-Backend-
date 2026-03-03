package com.ikonex.ibs_api.customer.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "users", schema = "public")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomerUser {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "users_idxno_seq")
    @SequenceGenerator(name = "users_idxno_seq", sequenceName = "users_idxno_seq", allocationSize = 1)
    private Long idxno;

    @Column(nullable = false, unique = true, length = 50)
    private String username;

    @Column(nullable = false, unique = true, length = 20)
    private String userid;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String password;

    @Column(nullable = false, length = 20)
    @Builder.Default
    private String role = "05";

    // DB column is "fname"
    @Column(name = "fname", nullable = false, length = 50)
    private String firstname;

    @Column(name = "middle_name", length = 50)
    private String middleName;

    // lname stored in other_name column
    @Column(name = "other_name", length = 50)
    private String otherName;

    // GENERATED ALWAYS column — Postgres computes this; never insert/update
    @Column(name = "full_name", insertable = false, updatable = false, length = 200)
    private String fullName;

    @Column(unique = true, length = 100)
    private String email;

    @Column(name = "phone_number", unique = true, length = 20)
    private String phoneNumber;

    // DB column is "isactive"
    @Column(name = "isactive")
    @Builder.Default
    private Boolean isActive = true;

    @Column(name = "created_at")
    @CreationTimestamp
    private LocalDateTime createdAt;
}
