package com.libo.inventory.submission.service;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;

import java.util.List;
import java.util.Optional;

public interface AdjustmentTemplateService {
    record AvailableType(String requestType, String displayName) {}

    Optional<AdjustmentTemplate> getActiveTemplate(String requestType);

    Optional<AdjustmentTemplate> getCommonTemplate();

    /** Includes retired versions of both common and type-specific templates. */
    Optional<AdjustmentTemplate> getTemplateByVersion(String requestType, int version);

    List<AvailableType> getAvailableTypes();
}
