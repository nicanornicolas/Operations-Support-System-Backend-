package com.ikonex.ibs_api.notification.service;

import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.util.Properties;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailSenderService {

    private final NotificationProviderRepository providerRepository;
    private final EncryptionUtil encryptionUtil;

    /**
     * Send a plain-text or HTML email using the active EMAIL provider.
     *
     * @param toEmail   recipient address
     * @param subject   email subject
     * @param body      email body (HTML supported)
     * @param isHtml    true → body rendered as HTML
     */
    public void send(String toEmail, String subject, String body, boolean isHtml) {
        // ── 1. Load active EMAIL provider from DB ────────────────────────────
        NotificationProvider provider = providerRepository
                .findByChannelAndIsActiveTrue("EMAIL")          // see note below
                .stream()
                .findFirst()
                .orElseThrow(() -> new RuntimeException(
                        "No active EMAIL provider configured in notification_providers"));

        // ── 2. Decrypt the SMTP password ─────────────────────────────────────
        String smtpPassword = encryptionUtil.decrypt(provider.getApiSecret());

        // ── 3. Build a dynamic JavaMailSender from DB values ─────────────────
        JavaMailSenderImpl mailSender = buildMailSender(provider, smtpPassword);

        // ── 4. Compose & send ────────────────────────────────────────────────
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(provider.getFromEmail(), provider.getFromName());
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(body, isHtml);

            mailSender.send(message);
            log.info("Email sent to {} via provider '{}'", toEmail, provider.getProviderName());

        } catch (Exception e) {
            log.error("Failed to send email to {}: {}", toEmail, e.getMessage(), e);
            throw new RuntimeException("Email delivery failed: " + e.getMessage(), e);
        }
    }

    // ── Helper: build JavaMailSender from NotificationProvider ───────────────
    private JavaMailSenderImpl buildMailSender(NotificationProvider provider, String password) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();

        /*
         * apiUrl  → expected format: "smtp.gmail.com:587"
         *           or just "smtp.gmail.com" (defaults to port 587)
         * apiKey  → SMTP username  (e.g. your Gmail address)
         * apiSecret (decrypted) → SMTP password / app-password
         */
        String apiUrl = provider.getApiUrl();
        if (apiUrl != null && apiUrl.contains(":")) {
            String[] parts = apiUrl.split(":");
            sender.setHost(parts[0]);
            sender.setPort(Integer.parseInt(parts[1].trim()));
        } else {
            sender.setHost(apiUrl);
            sender.setPort(587);           // sensible default
        }

        sender.setUsername(provider.getApiKey());   // SMTP user
        sender.setPassword(password);               // decrypted secret

        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.connectiontimeout", "5000");
        props.put("mail.smtp.timeout", "5000");

        return sender;
    }
}