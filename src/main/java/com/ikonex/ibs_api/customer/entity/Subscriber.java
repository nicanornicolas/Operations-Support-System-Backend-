package com.ikonex.ibs_api.customer.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "subscribers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Subscriber {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(nullable = false, length = 100)
    private String acno;

    @Column(length = 50)
    private String accesspoint;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String ip;

  
    @Column(name = "\"package\"", nullable = false, columnDefinition = "TEXT")
    private String packageName;

    @Column(nullable = false, length = 50)
    private String custtype;

    @Column(name = "issub_active")
    @Builder.Default
    private Boolean isSubActive = true;

    @Column(name = "lastactivedate")
    private LocalDateTime lastActiveDate;

   
    @Column(name = "user_idxno")
    private Long userIdxno;
    
    @Column(name = "expiry_date")
    private LocalDateTime expiryDate;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;
}