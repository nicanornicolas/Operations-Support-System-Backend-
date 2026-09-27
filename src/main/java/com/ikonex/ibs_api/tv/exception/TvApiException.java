package com.ikonex.ibs_api.tv.exception;

import com.ikonex.ibs_api.common.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TV error with a stable machine code and string-valued data.
 * <p>
 * Rendered by {@code TvPrepaymentController} as the standard envelope:
 * {@code {status, success:false, message:<code>, data:{code, detail, requestId, ...}, timestamp}}.
 * {@code message} is always the stable code so clients can switch on it;
 * {@code data.detail} is human text and may change.
 */
public class TvApiException extends ApiException {

    private final String code;
    private final Map<String, String> data;

    public TvApiException(HttpStatus status, String code, String detail) {
        this(status, code, detail, Map.of());
    }

    public TvApiException(HttpStatus status, String code, String detail, Map<String, String> extra) {
        super(detail, status);
        this.code = code;
        Map<String, String> d = new LinkedHashMap<>();
        d.put("code", code);
        d.put("detail", detail);
        if (extra != null) {
            d.putAll(extra);
        }
        this.data = d;
    }

    public String getCode() {
        return code;
    }

    public Map<String, String> getData() {
        return data;
    }
}
