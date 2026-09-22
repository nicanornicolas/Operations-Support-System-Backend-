package com.ikonex.ibs_api.subscriber.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;
import org.springframework.data.domain.Page;

@Data
@Builder
@Schema(description = "Unified subscriber hub response.")
public class SubscriberHubResponse {
    private SubscriberHubKpis kpis;
    private Page<SubscriberHubRow> rows;
}
