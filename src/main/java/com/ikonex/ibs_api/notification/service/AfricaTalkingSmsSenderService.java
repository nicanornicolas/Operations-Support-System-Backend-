package com.ikonex.ibs_api.notification.service;

import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class AfricaTalkingSmsSenderService implements SmsSenderService {

private static final String SMS_URL =
        "https://api.africastalking.com/version1/messaging";

private final NotificationProviderRepository repository;
private final EncryptionUtil encryptionUtil;
private final RestTemplate restTemplate;

@Override
public void sendSms(String phoneNumber, String message) {

    validate(phoneNumber, message);

    NotificationProvider provider = repository
            .findFirstByChannelAndProviderNameAndIsActive(
                    "SMS",
                    "AFRICASTALKING",
                    true)
            .orElseThrow(() ->
                    new RuntimeException(
                            "No active AfricaTalking provider found"));

    String username = provider.getApiKey();
    String apiKey = encryptionUtil.decrypt(
            provider.getApiSecret());

    String senderId = provider.getSenderId();

    try {

        HttpHeaders headers = new HttpHeaders();

        headers.setContentType(
                MediaType.APPLICATION_FORM_URLENCODED);

        headers.set("apiKey", apiKey);

        MultiValueMap<String, String> body =
                new LinkedMultiValueMap<>();

        body.add("username", username);
        body.add("to", phoneNumber);
        body.add("message", message);

        if (senderId != null &&
                !senderId.isBlank()) {

            body.add("from", senderId);
        }

        HttpEntity<MultiValueMap<String, String>>
                request =
                new HttpEntity<>(
                        body,
                        headers);

        log.info(
                "Sending SMS via AfricaTalking. Username={}, SenderId={}, Phone={}",
                username,
                senderId,
                phoneNumber);

        ResponseEntity<String> response =
                restTemplate.postForEntity(
                        SMS_URL,
                        request,
                        String.class);

        log.info(
                "AfricaTalking Status Code: {}",
                response.getStatusCode());

        log.info(
                "AfricaTalking Response: {}",
                response.getBody());

        if (!response.getStatusCode().is2xxSuccessful()) {

            throw new RuntimeException(
                    "SMS failed. Response: "
                            + response.getBody());
        }

        log.info(
                "SMS successfully submitted to {}",
                phoneNumber);

    } catch (Exception ex) {

        log.error(
                "Failed sending SMS to {}",
                phoneNumber,
                ex);

        throw new RuntimeException(
                "AfricaTalking SMS sending failed: "
                        + ex.getMessage(),
                ex);
    }
}

private void validate(
        String phoneNumber,
        String message) {

    if (phoneNumber == null ||
            phoneNumber.isBlank()) {

        throw new RuntimeException(
                "Phone number is required");
    }

    if (!phoneNumber.startsWith("+")) {

        throw new RuntimeException(
                "Phone number must be in international format");
    }

    if (message == null ||
            message.isBlank()) {

        throw new RuntimeException(
                "Message cannot be empty");
    }
}

}
