package com.ikonex.ibs_api.systemsetup.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "roles",
       uniqueConstraints = {@UniqueConstraint(columnNames = "role_code"),@UniqueConstraint(columnNames = "name")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Role {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(name = "role_code", nullable = false, length = 10)
    private String roleCode;

    @Column(nullable = false, length = 50)
    private String name;

    private String description;

    @Column(name = "created_at", insertable = false, updatable = false)
    private OffsetDateTime createdAt;
}