package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;

@Data
public class MenuItemRequest {

    private Long parentId;
    private String label;
    private String route;
    private String icon;
    private Integer sortOrder;
    private Boolean isActive;
    private String menuId;
}