package com.ikonex.ibs_api.customer.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "sms_messages")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SmsMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    @Column(name = "phone_number", length = 20)
    private String phoneNumber;

    @Column(length = 10, nullable = false)
    @Builder.Default
    private String direction = "OUTBOUND";

    @Column(name = "template_code", length = 60)
    private String templateCode;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(length = 20, nullable = false)
    @Builder.Default
    private String status = "SENT";

    @Column(name = "sent_at", nullable = false, updatable = false)
    private LocalDateTime sentAt;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @PrePersist
    protected void onCreate() {
        if (sentAt == null) {
            sentAt = BusinessTime.nowEat();
        }
    }
}