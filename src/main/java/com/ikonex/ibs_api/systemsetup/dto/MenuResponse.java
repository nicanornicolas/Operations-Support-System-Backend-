package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class MenuResponse {

	private Long idxno;   
    private String label;
    private String route;
    private String icon;
    private Integer sortOrder;
    private List<MenuResponse> children;
}