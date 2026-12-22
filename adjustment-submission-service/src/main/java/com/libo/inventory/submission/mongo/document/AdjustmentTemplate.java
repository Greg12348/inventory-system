package com.libo.inventory.submission.mongo.document;

import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.MongoId;

import java.util.List;

@Document(collection = "adjustment_templates")
public record AdjustmentTemplate(
        @MongoId String id,
        String requestType,
        String displayName,
        int version,
        boolean active,
        List<FieldDefinition> fields) {

    // Match the optional constraints in mongo/seed-templates.js.
    public record FieldDefinition(String name, String label, TemplateFieldType type, boolean required,
                                  List<String> options, TemplateFieldType itemType, Boolean integer,
                                  Long min, Integer maxLength) {}
}
