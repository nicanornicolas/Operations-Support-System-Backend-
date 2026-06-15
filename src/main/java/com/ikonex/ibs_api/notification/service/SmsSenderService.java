package com.ikonex.ibs_api.notification.service;

public interface SmsSenderService {
    void sendSms(String phoneNumber, String message);
}