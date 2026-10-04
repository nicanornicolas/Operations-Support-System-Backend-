package com.ikonex.ibs_api.systemsetup.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "menu_items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MenuItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(name = "parent_id")
    private Long parentId;

    @Column(nullable = false, length = 100)
    private String label;

    @Column(length = 255)
    private String route;

    @Column(length = 100)
    private String icon;

    @Column(name = "sort_order")
    @Builder.Default
    private Integer sortOrder = 0;

    @Column(name = "is_active")
    @Builder.Default
    private Boolean isActive = true;

    @Column(name = "created_at")
    private OffsetDateTime createdAt;

    @Column(name = "menu_id", nullable = false, length = 100)
    private String menuId;

    @Column(name = "permission_key", length = 100)
    private String permissionKey;

    @PrePersist
    public void prePersist() {
        this.createdAt = OffsetDateTime.now();
    }
}