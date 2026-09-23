package com.ikonex.ibs_api.customer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImportClientResultDto {
    private long totalRows;
    private long successCount;
    private long failedCount;
    @Builder.Default
    private List<ImportClientErrorDto> errors = new ArrayList<>();

    public void addSuccess() {
        this.successCount++;
    }

    public void addError(long rowNumber, String message) {
        this.failedCount++;
        this.errors.add(new ImportClientErrorDto(rowNumber, message));
    }

    public void addTotalRows(long count) {
        this.totalRows += count;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ImportClientErrorDto {
        private long rowNumber;
        private String message;
    }
}
