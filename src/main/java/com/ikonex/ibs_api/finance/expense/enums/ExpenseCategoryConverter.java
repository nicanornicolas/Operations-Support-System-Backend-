package com.ikonex.ibs_api.finance.expense.enums;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class ExpenseCategoryConverter implements AttributeConverter<ExpenseCategory, String> {

    @Override
    public String convertToDatabaseColumn(ExpenseCategory attribute) {
        return attribute == null ? ExpenseCategory.OTHER.name() : attribute.name();
    }

    @Override
    public ExpenseCategory convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.isBlank()) {
            return ExpenseCategory.OTHER;
        }
        try {
            return ExpenseCategory.valueOf(dbData.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return ExpenseCategory.OTHER;
        }
    }
}
