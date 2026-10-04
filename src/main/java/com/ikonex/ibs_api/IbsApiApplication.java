package com.ikonex.ibs_api;

import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;

import java.time.ZoneId;

/** Scheduling is enabled by {@link com.ikonex.ibs_api.config.SchedulingConfig} (switchable). */
@SpringBootApplication
@EnableCaching
@Slf4j
public class IbsApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(IbsApiApplication.class, args);
	}

	@PostConstruct
	void logTimezone() {
		ZoneId system = ZoneId.systemDefault();
		ZoneId eat = BusinessTime.EAT_ZONE;
		if (!system.equals(eat)) {
			log.warn("[Timezone] JVM default timezone is {}, business timezone is {}. Billing uses Africa/Nairobi explicitly.", system, eat);
			return;
		}
		log.info("[Timezone] JVM default timezone is {}, business timezone is {}", system, eat);
	}
}
