package com.ikonex.ibs_api.notification.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Email, sent through NotifyHub (the email account is set up in NotifyHub, per business).
 *
 * <ul>
 *   <li>{@link #send}: never throws. When NotifyHub has no key or refuses, the email is printed
 *       to the log instead, so login, OTP and alert flows never break because mail is down.</li>
 *   <li>{@link #sendStrict}: throws when the email is not accepted and prints nothing. Used for
 *       sign-in codes, where a silent fallback would lock people out and put the code in the log.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailSenderService {

    private final NotifyHubClient notifyHub;

    public void send(String toEmail, String subject, String body, boolean isHtml) {
        NotifyHubClient.Result r = notifyHub.send(message(toEmail, subject, body, isHtml));
        if (r.accepted()) {
            log.info("[EMAIL] handed to NotifyHub id={} to={}", r.id(), toEmail);
            return;
        }
        log.warn("[EMAIL-BYPASS] NotifyHub did not take the email ({}: {}). Printing to console:", r.status(), r.error());
        printEmailToConsole(toEmail, subject, body);
    }

    /**
     * Sends through NotifyHub or throws. Nothing is printed: used for sign-in codes, where a
     * silent fallback would lock people out and put the code in the log.
     */
    public void sendStrict(String toEmail, String subject, String body, boolean isHtml) {
        if (!notifyHub.isConfigured()) {
            throw new IllegalStateException("No active email provider");
        }
        NotifyHubClient.Result r = notifyHub.send(message(toEmail, subject, body, isHtml));
        if (!r.accepted()) {
            throw new IllegalStateException("The email could not be sent: " + r.status()
                    + (r.error() == null ? "" : " " + r.error()));
        }
        log.info("[EMAIL] Dispatched to {} via NotifyHub id={}", toEmail, r.id());
    }

    private static NotifyHubClient.Message message(String toEmail, String subject, String body, boolean isHtml) {
        return isHtml
                ? NotifyHubClient.Message.email(toEmail, subject, null, body)
                : NotifyHubClient.Message.email(toEmail, subject, body, null);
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
