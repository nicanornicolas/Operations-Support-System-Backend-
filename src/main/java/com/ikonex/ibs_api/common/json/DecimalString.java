package com.ikonex.ibs_api.common.json;

import com.fasterxml.jackson.annotation.JacksonAnnotationsInside;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Serializes a numeric field as a JSON string ({@code "1234.50"}) instead of a
 * JSON number.
 * <p>
 * API contract (BACKEND_API_CONCERNS #6, #7): money is a decimal string at scale 2
 * in the currency named by the response (KES unless stated), and byte counters are
 * integer strings. JavaScript parses JSON numbers into IEEE-754 doubles, which
 * silently round past 2^53 (about 9.007e15), so {@code 100000000000000.01} or a
 * large RADIUS byte total would be corrupted before any frontend code runs.
 * Clients must display these values as-is or use a decimal library; they must not
 * do arithmetic on them with JavaScript {@code Number}.
 * <p>
 * Use on {@code BigDecimal}, {@code BigInteger}, {@code Long} and primitive
 * {@code long} fields. A null field stays JSON {@code null}.
 */
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@JacksonAnnotationsInside
@JsonFormat(shape = JsonFormat.Shape.STRING)
public @interface DecimalString {
}
