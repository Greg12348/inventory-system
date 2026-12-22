package com.libo.inventory.submission.service;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate.FieldDefinition;
import com.libo.inventory.submission.mongo.document.TemplateFieldType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@Component
public class TemplateValidator {
    public record FieldError(String field, String message) {}

    public List<FieldError> validate(MergedTemplate template, Map<String, ?> values) {
        var errors = new ArrayList<FieldError>();
        for (var field : template.fieldsByName().values()) {
            Object value = values.get(field.name());
            if (field.required() && isEmpty(value)) {
                errors.add(new FieldError(field.name(), "Field is required"));
            } else if (value != null) {
                if (field.type() == TemplateFieldType.ARRAY) {
                    validateArray(field, value, errors);
                } else {
                    validateScalar(field, field.type(), field.name(), value, errors);
                }
            }
        }
        for (String name : values.keySet()) {
            if (!template.fieldsByName().containsKey(name)) {
                errors.add(new FieldError(name, "Unknown field"));
            }
        }
        return List.copyOf(errors);
    }

    private static void validateArray(FieldDefinition field, Object value, List<FieldError> errors) {
        if (value instanceof Object[] array) {
            value = Arrays.asList(array);
        }
        if (!(value instanceof List<?> items)) {
            errors.add(new FieldError(field.name(), "Expected ARRAY"));
            return;
        }
        if (field.itemType() != null) {
            for (int i = 0; i < items.size(); i++) {
                validateScalar(field, field.itemType(), field.name() + "[" + i + "]", items.get(i), errors);
            }
        }
    }

    private static void validateScalar(FieldDefinition field, TemplateFieldType type, String path,
                                       Object value, List<FieldError> errors) {
        boolean valid = switch (type) {
            case STRING, ENUM -> value instanceof String;
            case NUMBER -> value instanceof Number;
            case BOOLEAN -> value instanceof Boolean;
            case DATE, DATETIME -> value instanceof String text && validDate(type, text);
            case ARRAY -> value instanceof List<?> || value instanceof Object[];
        };
        if (!valid) {
            errors.add(new FieldError(path, "Expected " + type));
            return;
        }
        if (value instanceof String text) {
            if (type == TemplateFieldType.ENUM && (field.options() == null || !field.options().contains(text))) {
                errors.add(new FieldError(path, "Value is not an allowed option"));
            }
            if (field.maxLength() != null && text.codePointCount(0, text.length()) > field.maxLength()) {
                errors.add(new FieldError(path, "Maximum length is " + field.maxLength()));
            }
        } else if (value instanceof Number number) {
            validateNumber(field, path, number, errors);
        }
    }

    private static boolean validDate(TemplateFieldType type, String text) {
        try {
            if (type == TemplateFieldType.DATE) {
                LocalDate.parse(text);
            } else {
                DateTimeFormatter.ISO_DATE_TIME.parse(text);
            }
            return true;
        } catch (DateTimeParseException invalid) {
            return false;
        }
    }

    private static void validateNumber(FieldDefinition field, String path, Number number, List<FieldError> errors) {
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(number.toString());
        } catch (NumberFormatException invalid) {
            errors.add(new FieldError(path, "Expected a finite number"));
            return;
        }
        if (Boolean.TRUE.equals(field.integer()) && decimal.stripTrailingZeros().scale() > 0) {
            errors.add(new FieldError(path, "Expected an integer"));
        }
        if (field.min() != null && decimal.compareTo(BigDecimal.valueOf(field.min())) < 0) {
            errors.add(new FieldError(path, "Minimum value is " + field.min()));
        }
    }

    private static boolean isEmpty(Object value) {
        return value == null
                || value instanceof String text && text.isBlank()
                || value instanceof Collection<?> items && items.isEmpty()
                || value instanceof Object[] array && array.length == 0;
    }
}
