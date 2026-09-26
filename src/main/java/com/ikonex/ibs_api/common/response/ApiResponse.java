package com.ikonex.ibs_api.common.response;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

@Data
@Builder
public class ApiResponse<T> {

    private int status;
    private boolean success;
    private String message;
    private T data;

    /**
     * Set by callers with {@code LocalDateTime.now()} (JVM default zone). Not
     * serialized directly: a bare local datetime has no offset and would be read
     * in the browser's zone. See {@link #getTimestampUtc()}.
     */
    @JsonIgnore
    private LocalDateTime timestamp;

    /**
     * Response time as a UTC ISO-8601 instant ({@code ...Z}). Every caller builds
     * the local value with {@code LocalDateTime.now()}, which uses the JVM default
     * zone, so converting with that same zone is exact.
     */
    @JsonProperty("timestamp")
    public Instant getTimestampUtc() {
        return timestamp == null ? null : timestamp.atZone(ZoneId.systemDefault()).toInstant();
    }
}
