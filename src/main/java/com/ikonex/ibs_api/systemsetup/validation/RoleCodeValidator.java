package com.ikonex.ibs_api.systemsetup.validation;

import com.ikonex.ibs_api.systemsetup.RoleCodes;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class RoleCodeValidator implements ConstraintValidator<RoleCode, String> {
    @Override public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) return true; // @NotBlank owns the missing-value message.
        var normalized = RoleCodes.normalize(value);
        return normalized.isPresent();
    }
}
