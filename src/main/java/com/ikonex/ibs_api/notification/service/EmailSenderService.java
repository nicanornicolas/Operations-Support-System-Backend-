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

import java.util.Optional;
import java.util.Properties;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailSenderService {

    private final NotificationProviderRepository providerRepository;
    private final EncryptionUtil encryptionUtil;

    /**
     * Send a plain-text or HTML email using the active EMAIL provider.
     * If no provider is configured, decryption fails, or SMTP dispatch fails,
     * the email content is printed to the console and the method returns
     * normally instead of throwing — preventing login/auth flows from
     * breaking when outbound mail is unavailable.
     */
    public void send(String toEmail, String subject, String body, boolean isHtml) {
        try {
            Optional<NotificationProvider> providerOpt = providerRepository.findByChannelAndIsActiveTrue("EMAIL");

            if (providerOpt.isEmpty()) {
                log.warn("[EMAIL-BYPASS] No active EMAIL provider configured. Printing to console:");
                printEmailToConsole(toEmail, subject, body);
                return;
            }

            NotificationProvider provider = providerOpt.get();
            String smtpPassword;

            try {
                smtpPassword = encryptionUtil.decrypt(provider.getApiSecret());
            } catch (Exception e) {
                log.warn("[EMAIL-BYPASS] Could not decrypt SMTP password. Falling back to console output.");
                printEmailToConsole(toEmail, subject, body);
                return;
            }

            JavaMailSenderImpl mailSender = buildMailSender(provider, smtpPassword);

            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(provider.getFromEmail(), provider.getFromName());
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(body, isHtml);

            mailSender.send(message);
            log.info("[EMAIL] Successfully dispatched email to {}", toEmail);

        } catch (Exception e) {
            log.warn("[EMAIL-BYPASS] Outbound SMTP dispatch failed ({}). Fallback to console output.", e.getMessage());
            printEmailToConsole(toEmail, subject, body);
        }
    }

    /**
     * Sends through the active EMAIL provider or throws. Nothing is printed: used for
     * sign-in codes, where a silent fallback would lock people out and put the code in the log.
     */
    public void sendStrict(String toEmail, String subject, String body, boolean isHtml) {
        NotificationProvider provider = providerRepository.findByChannelAndIsActiveTrue("EMAIL")
                .orElseThrow(() -> new IllegalStateException("No active email provider"));
        String smtpPassword;
        try {
            smtpPassword = encryptionUtil.decrypt(provider.getApiSecret());
        } catch (Exception e) {
            throw new IllegalStateException("The email provider's password could not be read", e);
        }
        try {
            JavaMailSenderImpl mailSender = buildMailSender(provider, smtpPassword);
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(provider.getFromEmail(), provider.getFromName());
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(body, isHtml);
            mailSender.send(message);
        } catch (Exception e) {
            throw new IllegalStateException("The email could not be sent: " + e.getMessage(), e);
        }
        log.info("[EMAIL] Dispatched to {}", toEmail);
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
        props.put("mail.smtp.connectiontimeout", "3000");
        props.put("mail.smtp.timeout", "3000");

        return sender;
    }

    private void printEmailToConsole(String to, String subject, String body) {
        log.info("""

                ==================== [OUTBOUND EMAIL CONSOLE CAPTURE] ====================
                TO      : {}
                SUBJECT : {}
                BODY    :
                {}
                ==========================================================================
                """, to, subject, body);
    }
}
