package com.ikonex.ibs_api.networkdiscovery.dto;

import lombok.Builder;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Builder
public class TopologyNodeDto {

    private Long id;

    private String name;

    private String ipAddress;

    private String nodeStatus;

    @Builder.Default
    private List<TopologyNodeDto> children =
            new ArrayList<>();
}