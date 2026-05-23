package com.ikonex.ibs_api.networkdiscovery.dto;

import com.ikonex.ibs_api.networkdiscovery.enums.RouterActionType;

import lombok.Data;

@Data
public class RouterActionRequest {

    private RouterActionType action;

    private String notes;
}