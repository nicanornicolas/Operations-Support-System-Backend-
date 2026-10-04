package com.ikonex.ibs_api.bulkalerts.core.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.LocalTime;

/**
 * Tunables for the bulk alerts module. Every value has a safe default, so the
 * module runs without adding anything to application.properties. Override with
 * {@code bulkalerts.*} properties or BULKALERTS_* environment variables.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "bulkalerts")
public class BulkAlertProperties {

    /** Country code used to normalise local numbers (07XX -> 2547XX). */
    private String defaultCountryCode = "254";

    private final Platform platform = new Platform();
    private final Worker worker = new Worker();
    private final Scheduler scheduler = new Scheduler();
    private final Sms sms = new Sms();
    private final Campaign campaign = new Campaign();

    @Getter
    @Setter
    public static class Platform {
        /** Name used for {{tenantName}} in platform-default messages. */
        private String name = "Ikonex Systems";
        private String supportPhone;
        private String supportEmail;
    }

    @Getter
    @Setter
    public static class Worker {
        /** Turn the delivery worker off, e.g. on a secondary instance. */
        private boolean enabled = true;
        /** Messages claimed per poll. */
        private int batchSize = 50;
        /** How long a claimed message stays locked before another worker may retry it. */
        private int lockMinutes = 2;
    }

    @Getter
    @Setter
    public static class Scheduler {
        private boolean enabled = true;
        /** Time EOD campaigns run. */
        private LocalTime eodTime = LocalTime.of(18, 0);
        /** Time BEOD campaigns run. */
        private LocalTime beodTime = LocalTime.of(8, 0);
    }

    @Getter
    @Setter
    public static class Sms {
        private String africasTalkingUrl = "https://api.africastalking.com/version1/messaging";
        private String africasTalkingSandboxUrl = "https://api.sandbox.africastalking.com/version1/messaging";
        private int connectTimeoutMs = 10_000;
        private int readTimeoutMs = 30_000;
    }

    @Getter
    @Setter
    public static class Campaign {
        /** Recipients written per transaction when a campaign is queued. */
        private int chunkSize = 500;
        /** Hard cap on recipients per campaign send, protects credits from mistakes. */
        private int maxRecipients = 50_000;
    }
}
