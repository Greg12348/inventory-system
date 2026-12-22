package com.libo.inventory.submission.service;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;
import com.libo.inventory.submission.mongo.document.AdjustmentTemplate.FieldDefinition;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MergedTemplate {
    private final AdjustmentTemplate common;
    private final AdjustmentTemplate specific;
    private final Map<String, FieldDefinition> fieldsByName;

    public MergedTemplate(AdjustmentTemplate common, AdjustmentTemplate specific) {
        this.common = common;
        this.specific = specific;
        var fields = new LinkedHashMap<String, FieldDefinition>();
        for (var template : List.of(common, specific)) {
            for (var field : template.fields()) {
                if (fields.putIfAbsent(field.name(), field) != null) {
                    throw new DuplicateFieldException(field.name());
                }
            }
        }
        fieldsByName = Collections.unmodifiableMap(fields);
    }

    public AdjustmentTemplate common() { return common; }
    public AdjustmentTemplate specific() { return specific; }
    public Map<String, FieldDefinition> fieldsByName() { return fieldsByName; }

    public static final class DuplicateFieldException extends IllegalStateException {
        private DuplicateFieldException(String name) {
            super("Duplicate template field: " + name);
        }
    }
}
