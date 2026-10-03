package com.ikonex.ibs_api.systemsetup.dto;

import java.util.List;

public record SystemUserPageResponse(
        List<SystemUserResponse> content,
        long totalElements,
        int totalPages,
        int number,
        int size) {
}
