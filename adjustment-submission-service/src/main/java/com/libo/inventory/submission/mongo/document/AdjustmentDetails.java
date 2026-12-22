package com.libo.inventory.submission.mongo.document;

import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.MongoId;

import java.util.Map;

@Document(collection = "adjustment_details")
public record AdjustmentDetails(
        @MongoId String requestId,
        String requestType,
        int commonTemplateVersion,
        int templateVersion,
        Map<String, Object> details) {}
