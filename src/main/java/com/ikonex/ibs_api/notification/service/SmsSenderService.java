package com.ikonex.ibs_api.notification.service;

public interface SmsSenderService {

    /**
     * Hands one message to the provider and reports the provider's answer. Never throws for
     * a provider or network failure: those come back as a not-accepted result, so the queue
     * can decide whether to retry.
     *
     * @param phoneNumber international format, e.g. +254712345678
     */
    SmsSendResult sendSms(String phoneNumber, String message);
}
