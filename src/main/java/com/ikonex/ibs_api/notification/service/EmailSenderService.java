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

    /**-----very important to note: 21-03-2026: mogada
     * Send a plain-text or HTML email using the active EMAIL provider.
     *
     * @param toEmail   recipient address
     * @param subject   email subject
     * @param body      email body (HTML supported)
     * @param isHtml    true → body rendered as HTML
     */
    public void send(String toEmail, String subject, String body, boolean isHtml) {
        NotificationProvider provider = providerRepository
                .findByChannelAndIsActiveTrue("EMAIL")          
                .stream()
                .findFirst()
                .orElseThrow(() -> new RuntimeException(
                        "No active EMAIL provider configured in notification_providers"));
     
        String smtpPassword = encryptionUtil.decrypt(provider.getApiSecret());

        JavaMailSenderImpl mailSender = buildMailSender(provider, smtpPassword);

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

    private JavaMailSenderImpl buildMailSender(NotificationProvider provider, String password) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();

        String apiUrl = provider.getApiUrl();
        if (apiUrl != null && apiUrl.contains(":")) {
            String[] parts = apiUrl.split(":");
            sender.setHost(parts[0]);
            sender.setPort(Integer.parseInt(parts[1].trim()));
        } else {
            sender.setHost(apiUrl);
            sender.setPort(587);           
        }

        sender.setUsername(provider.getApiKey());   
        sender.setPassword(password);               

        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.connectiontimeout", "5000");
        props.put("mail.smtp.timeout", "5000");

        return sender;
    }
}