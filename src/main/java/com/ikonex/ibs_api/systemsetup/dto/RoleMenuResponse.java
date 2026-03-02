package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class RoleMenuResponse {

    private String label;
    private String route;
    private String icon;
    private Integer sortOrder;

    private Boolean canView;
    private Boolean canCreate;
    private Boolean canEdit;
    private Boolean canDelete;

    private List<RoleMenuResponse> children;
}