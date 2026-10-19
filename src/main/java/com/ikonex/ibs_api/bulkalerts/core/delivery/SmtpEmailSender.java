package com.ikonex.ibs_api.bulkalerts.core.delivery;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.MailEncryption;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends email through the tenant's (or platform's) own SMTP server.
 * A mail sender is built per setup and cached until the setup changes.
 */
@Slf4j
@Component
public class SmtpEmailSender implements ChannelSender {

    private static final int TIMEOUT_MS = 15_000;

    private final Map<String, JavaMailSenderImpl> cache = new ConcurrentHashMap<>();

    @Override
    public AlertChannel channel() {
        return AlertChannel.EMAIL;
    }

    @Override
    public String provider() {
        return "SMTP";
    }

    @Override
    public SendResult send(OutboundMessage message, BulkAlertSetup setup, SetupSecrets secrets) {
        if (setup.getFromEmail() == null || setup.getMailHost() == null) {
            return SendResult.permanentFailure("Email setup is incomplete (host or from address missing).", null);
        }
        try {
            JavaMailSenderImpl mailSender = senderFor(setup, secrets);
            MimeMessage mime = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(setup.getFromEmail(),
                    setup.getFromName() == null ? setup.getFromEmail() : setup.getFromName(), StandardCharsets.UTF_8.name()));
            if (setup.getReplyTo() != null && !setup.getReplyTo().isBlank()) {
                helper.setReplyTo(setup.getReplyTo());
            }
            helper.setTo(message.recipient());
            helper.setSubject(message.subject() == null ? "" : message.subject());
            String body = message.body() == null ? "" : message.body();
            helper.setText(toPlainText(body), body);
            mailSender.send(mime);
            return SendResult.sent(mime.getMessageID(), "Accepted by " + setup.getMailHost(), null);
        } catch (MailAuthenticationException e) {
            evict(setup);
            return SendResult.permanentFailure("SMTP login failed for " + setup.getMailHost()
                    + ". Check the username and password in the email setup.", e.getMessage());
        } catch (MailSendException e) {
            return classifySendFailure(e);
        } catch (MailException e) {
            return SendResult.retry("Could not reach mail server " + setup.getMailHost() + ": " + rootMessage(e), null);
        } catch (MessagingException | UnsupportedEncodingException e) {
            return SendResult.permanentFailure("Invalid email message: " + e.getMessage(), null);
        }
    }

    /** Opens and closes an SMTP connection to prove the credentials work, without sending. */
    public void testConnection(BulkAlertSetup setup, SetupSecrets secrets) throws MessagingException {
        senderFor(setup, secrets).testConnection();
    }

    public void evict(BulkAlertSetup setup) {
        cache.keySet().removeIf(k -> k.startsWith(setup.getIdxno() + ":"));
    }

    private JavaMailSenderImpl senderFor(BulkAlertSetup setup, SetupSecrets secrets) {
        String key = setup.getIdxno() + ":" + setup.getUpdatedAt() + ":" + setup.getCreatedAt();
        return cache.computeIfAbsent(key, k -> {
            evict(setup);
            return build(setup, secrets);
        });
    }

    private static JavaMailSenderImpl build(BulkAlertSetup setup, SetupSecrets secrets) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(setup.getMailHost());
        sender.setPort(setup.getMailPort() != null ? setup.getMailPort()
                : setup.getMailEncryption() == MailEncryption.SSL ? 465 : 587);
        sender.setUsername(setup.getMailUsername());
        sender.setPassword(secrets.mailPassword());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", String.valueOf(setup.isMailSmtpAuth()));
        props.put("mail.smtp.connectiontimeout", String.valueOf(TIMEOUT_MS));
        props.put("mail.smtp.timeout", String.valueOf(TIMEOUT_MS));
        props.put("mail.smtp.writetimeout", String.valueOf(TIMEOUT_MS));
        switch (setup.getMailEncryption()) {
            case STARTTLS -> {
                props.put("mail.smtp.starttls.enable", "true");
                props.put("mail.smtp.starttls.required", "true");
            }
            case SSL -> props.put("mail.smtp.ssl.enable", "true");
            case NONE -> { /* plain SMTP */ }
        }
        return sender;
    }

    /** A rejected recipient is permanent; anything else (server busy, dropped connection) is worth retrying. */
    private static SendResult classifySendFailure(MailSendException e) {
        for (Exception failed : e.getFailedMessages().values()) {
            if (failed instanceof SendFailedException sfe
                    && sfe.getInvalidAddresses() != null && sfe.getInvalidAddresses().length > 0) {
                return SendResult.permanentFailure("The mail server rejected the recipient address.", sfe.getMessage());
            }
            if (failed instanceof AuthenticationFailedException) {
                return SendResult.permanentFailure("SMTP login failed. Check the email setup credentials.", failed.getMessage());
            }
        }
        return SendResult.retry("Mail server did not accept the message: " + rootMessage(e), null);
    }

    private static String toPlainText(String html) {
        String text = html.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</p>", "\n\n").replaceAll("<[^>]+>", "");
        return HtmlUtils.htmlUnescape(text).trim();
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
