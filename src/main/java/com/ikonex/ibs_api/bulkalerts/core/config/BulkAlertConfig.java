package com.ikonex.ibs_api.bulkalerts.core.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Module wiring: binds {@code bulkalerts.*} properties. */
@Configuration
@EnableConfigurationProperties(BulkAlertProperties.class)
public class BulkAlertConfig {
}
