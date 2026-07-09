package com.ikonex.ibs_api.networkdevice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HotspotSessionStatsResponse {
    private long totalSessions;
    private long activeSessions;
    private long completedSessions;
    private long pendingSessions;
    private long failedSessions;
    private long totalUploadedBytes;
    private long totalDownloadedBytes;
}
