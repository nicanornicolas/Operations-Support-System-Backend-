package com.ikonex.ibs_api.authentication.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "otp_tokens")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class OtpToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String otp;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private boolean used;

    /** PASSWORD_RESET or SIGN_IN; a code is only ever accepted for its own purpose. */
    @Column(nullable = false, length = 20)
    @Builder.Default
    private String purpose = OtpToken.PASSWORD_RESET;

    public static final String PASSWORD_RESET = "PASSWORD_RESET";
    public static final String SIGN_IN = "SIGN_IN";

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
    }
}
