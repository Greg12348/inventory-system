package com.libo.inventory.submission.dto;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate.FieldDefinition;

import java.util.List;

public record AdjustmentTemplateResponse(
        String requestType,
        int commonTemplateVersion,
        int templateVersion,
        List<FieldDefinition> commonFields,
        List<FieldDefinition> specificFields) {}
