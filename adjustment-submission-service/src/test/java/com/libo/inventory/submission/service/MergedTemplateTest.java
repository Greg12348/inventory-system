package com.libo.inventory.submission.service;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;
import com.libo.inventory.submission.mongo.document.AdjustmentTemplate.FieldDefinition;
import com.libo.inventory.submission.mongo.document.TemplateFieldType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MergedTemplateTest {
    private final FieldDefinition quantity = new FieldDefinition("quantity", "Quantity",
            TemplateFieldType.NUMBER, true, null, null, true, 1L, null);
    private final AdjustmentTemplate common = new AdjustmentTemplate("COMMON_V1", "COMMON",
            "Common", 1, true, List.of(quantity));

    private MergedTemplate merge(FieldDefinition... fields) {
        return new MergedTemplate(common, new AdjustmentTemplate("DAMAGE_V2", "DAMAGE",
                "Damage", 2, true, List.of(fields)));
    }

    @Test
    void keepsOrderAndConstraints() {
        var severity = new FieldDefinition("severity", "Severity", TemplateFieldType.ENUM,
                true, List.of("LOW", "HIGH"), null, null, null, null);
        var fields = merge(severity).fieldsByName();
        assertIterableEquals(List.of("quantity", "severity"), fields.keySet());
        assertSame(quantity, fields.get("quantity"));
        assertSame(severity, fields.get("severity"));
        assertThrows(UnsupportedOperationException.class, fields::clear);
    }

    @Test
    void rejectsDuplicateNamesEvenWithDifferentRules() {
        var duplicate = new FieldDefinition("quantity", "Other", TemplateFieldType.STRING,
                false, null, null, null, null, null);
        assertThrows(MergedTemplate.DuplicateFieldException.class, () -> merge(duplicate).fieldsByName());
    }
}
