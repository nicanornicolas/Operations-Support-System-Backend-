package com.ikonex.ibs_api.notification.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Email, sent through NotifyHub (the email account is set up in NotifyHub, per business).
 * Same method as before, so callers (OTP, sysadmin login, tickets, router alerts) are unchanged.
 * Never throws: when NotifyHub has no key or refuses, the email is printed to the log instead.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailSenderService {

    private final NotifyHubClient notifyHub;

    public void send(String toEmail, String subject, String body, boolean isHtml) {
        NotifyHubClient.Message message = isHtml
                ? NotifyHubClient.Message.email(toEmail, subject, null, body)
                : NotifyHubClient.Message.email(toEmail, subject, body, null);
        NotifyHubClient.Result r = notifyHub.send(message);
        if (r.accepted()) {
            log.info("[EMAIL] handed to NotifyHub id={} to={}", r.id(), toEmail);
            return;
        }
        log.warn("[EMAIL-BYPASS] NotifyHub did not take the email ({}: {}). Printing to console:", r.status(), r.error());
        printEmailToConsole(toEmail, subject, body);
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