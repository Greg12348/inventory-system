package com.libo.inventory.submission.service;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;
import com.libo.inventory.submission.mongo.document.AdjustmentTemplate.FieldDefinition;
import com.libo.inventory.submission.mongo.document.TemplateFieldType;
import com.libo.inventory.submission.service.TemplateValidator.FieldError;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateValidatorTest {
    private final TemplateValidator validator = new TemplateValidator();

    private static FieldDefinition field(String name, TemplateFieldType type, boolean required) {
        return new FieldDefinition(name, name, type, required, null,
                type == TemplateFieldType.ARRAY ? TemplateFieldType.STRING : null, null, null, null);
    }

    private static MergedTemplate template(boolean requireRepairable) {
        var common = new AdjustmentTemplate("COMMON_V1", "COMMON", "Common", 1, true, List.of(
                field("quantity", TemplateFieldType.NUMBER, true),
                field("description", TemplateFieldType.STRING, false)));
        var specific = new AdjustmentTemplate("DAMAGE", "DAMAGE", "Damage", requireRepairable ? 2 : 1, true, List.of(
                field("location", TemplateFieldType.STRING, true),
                field("tags", TemplateFieldType.ARRAY, true),
                field("repairable", TemplateFieldType.BOOLEAN, requireRepairable)));
        return new MergedTemplate(common, specific);
    }

    private static MergedTemplate constrainedTemplate() {
        var common = new AdjustmentTemplate("COMMON_V1", "COMMON", "Common", 1, true, List.of(
                new FieldDefinition("quantity", "Quantity", TemplateFieldType.NUMBER, true,
                        null, null, true, 1L, null),
                new FieldDefinition("description", "Description", TemplateFieldType.STRING, false,
                        null, null, null, null, 3)));
        var specific = new AdjustmentTemplate("TEST_V1", "TEST", "Test", 1, true, List.of(
                new FieldDefinition("severity", "Severity", TemplateFieldType.ENUM, false,
                        List.of("LOW", "HIGH"), null, null, null, null),
                field("repairable", TemplateFieldType.BOOLEAN, false),
                field("expirationDate", TemplateFieldType.DATE, false),
                field("incidentTime", TemplateFieldType.DATETIME, false),
                field("witnesses", TemplateFieldType.ARRAY, false)));
        return new MergedTemplate(common, specific);
    }

    @Test
    void reportsUnknownKeysEvenWhenNullAlongsideKnownFieldErrors() {
        var values = new java.util.LinkedHashMap<String, Object>();
        values.put("quantity", 0);
        values.put("severity", "HIGH");
        values.put("Severity", null);
        values.put("approvalStatus", "APPROVED");
        assertEquals(List.of(new FieldError("quantity", "Minimum value is 1"),
                        new FieldError("Severity", "Unknown field"),
                        new FieldError("approvalStatus", "Unknown field")),
                validator.validate(constrainedTemplate(), values));
    }

    @Test
    void acceptsAllSevenTypesAtConstraintBoundaries() {
        assertTrue(validator.validate(constrainedTemplate(), Map.of(
                "quantity", 1.0, "description", "abc", "severity", "HIGH", "repairable", false,
                "expirationDate", "2024-02-29", "incidentTime", "2026-12-21T10:30:00",
                "witnesses", List.of("Tom", "Jack"))).isEmpty());
    }

    @Test
    void rejectsWrongTypesAndInvalidCalendarValuesWithoutCoercion() {
        var errors = validator.validate(constrainedTemplate(), Map.of(
                "quantity", "1", "description", 42, "severity", 1, "repairable", "false",
                "expirationDate", "2025-02-29", "incidentTime", "2026-12-21T25:00:00",
                "witnesses", "Tom"));
        assertEquals(List.of("Expected NUMBER", "Expected STRING", "Expected ENUM", "Expected BOOLEAN",
                "Expected DATE", "Expected DATETIME", "Expected ARRAY"),
                errors.stream().map(FieldError::message).toList());
    }

    @Test
    void reportsConstraintViolationsAndArrayItemPositions() {
        assertEquals(List.of(new FieldError("quantity", "Expected an integer"),
                        new FieldError("description", "Maximum length is 3"),
                        new FieldError("severity", "Value is not an allowed option"),
                        new FieldError("witnesses[1]", "Expected STRING")),
                validator.validate(constrainedTemplate(), Map.of("quantity", 1.5, "description", "abcd",
                        "severity", "high", "witnesses", List.of("Tom", 42))));
        assertEquals(List.of(new FieldError("quantity", "Minimum value is 1")),
                validator.validate(constrainedTemplate(), Map.of("quantity", 0)));
    }

    @Test
    void reportsAllMissingBlankNullAndEmptyValuesInTemplateOrder() {
        var values = new HashMap<String, Object>();
        values.put("location", "  \t");
        values.put("tags", List.of());
        values.put("repairable", null);
        assertEquals(List.of(
                new FieldError("quantity", "Field is required"),
                new FieldError("location", "Field is required"),
                new FieldError("tags", "Field is required"),
                new FieldError("repairable", "Field is required")), validator.validate(template(true), values));
    }

    @Test
    void respectsChangesToRequiredFlagAndAcceptsZeroAndFalse() {
        var values = new HashMap<String, Object>(Map.of("quantity", 0, "location", "A", "tags", List.of("fragile")));
        assertTrue(validator.validate(template(false), values).isEmpty());
        assertEquals(List.of(new FieldError("repairable", "Field is required")),
                validator.validate(template(true), values));
        values.put("repairable", false);
        assertTrue(validator.validate(template(true), values).isEmpty());
    }
}
