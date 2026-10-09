package com.ikonex.ibs_api.customer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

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
    /** Rows whose username is already a customer of the importing company; left unchanged. */
    private long skippedCount;
    /** Rows that were not imported, with the reason. */
    @Builder.Default
    private List<ImportClientErrorDto> errors = new ArrayList<>();
    @Builder.Default
    private List<ImportClientErrorDto> skipped = new ArrayList<>();
    /** Rows that were imported, but with something the operator must know or fix (shared phone, unknown package, ...). */
    @Builder.Default
    private List<ImportClientErrorDto> warnings = new ArrayList<>();
    /**
     * PPPoE logins created without a password in the CSV get a generated one, shown here once so it
     * can be set on the customer's router. Treat the response as secret. Empty on a dry run.
     */
    @Builder.Default
    private List<GeneratedCredentialDto> generatedCredentials = new ArrayList<>();

    public void addSuccess() {
        this.successCount++;
    }

    public void addError(long rowNumber, String message) {
        this.failedCount++;
        this.errors.add(new ImportClientErrorDto(rowNumber, message));
    }

    public void addSkipped(long rowNumber, String message) {
        this.skippedCount++;
        this.skipped.add(new ImportClientErrorDto(rowNumber, message));
    }

    public void addWarning(long rowNumber, String message) {
        this.warnings.add(new ImportClientErrorDto(rowNumber, message));
    }

    public void addGeneratedCredential(long rowNumber, String username, String password) {
        this.generatedCredentials.add(new GeneratedCredentialDto(rowNumber, username, password));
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

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GeneratedCredentialDto {
        private long rowNumber;
        private String username;
        @ToString.Exclude
        private String password;
    }
}
