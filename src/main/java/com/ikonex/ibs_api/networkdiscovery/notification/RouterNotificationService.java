package com.ikonex.ibs_api.networkdiscovery.notification;

import com.ikonex.ibs_api.notification.service.EmailSenderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RouterNotificationService {

    private final EmailSenderService emailSenderService;

    public void sendNewRouterDetected(
            String ip,
            String mac,
            String port
    ) {

        String body = """
                New Router Detected

                IP Address : %s
                MAC Address: %s
                Port       : %s

                Please finalize router setup.
                """
                .formatted(ip, mac, port);

        emailSenderService.send(
                "ogadamoses59@gmail.com",
                "IBS - New Router Detected",
                body,
                false
        );
    }
}