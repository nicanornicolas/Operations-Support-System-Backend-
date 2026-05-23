package com.ikonex.ibs_api.networkdiscovery.dto;

import lombok.Builder;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@Builder
public class MikrotikTopologyDto {

    private Long id;

    private String name;

    private String ipAddress;

    @Builder.Default
    private List<TopologyNodeDto> children =
            new ArrayList<>();
}