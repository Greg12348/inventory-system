package com.libo.inventory.submission.service.impl;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;
import com.libo.inventory.submission.mongo.repository.AdjustmentTemplateRepository;
import com.libo.inventory.submission.service.AdjustmentTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
@Profile("mongo")
@RequiredArgsConstructor
public class AdjustmentTemplateServiceImpl implements AdjustmentTemplateService {
    private static final String COMMON = "COMMON";
    private final AdjustmentTemplateRepository templates;

    @Override
    public Optional<AdjustmentTemplate> getActiveTemplate(String requestType) {
        if (COMMON.equals(requestType)) {
            return Optional.empty();
        }
        return templates.findByRequestTypeAndActiveTrue(requestType);
    }

    @Override
    public Optional<AdjustmentTemplate> getCommonTemplate() {
        return templates.findByRequestTypeAndActiveTrue(COMMON);
    }

    @Override
    public Optional<AdjustmentTemplate> getTemplateByVersion(String requestType, int version) {
        return templates.findByRequestTypeAndVersion(requestType, version);
    }

    @Override
    public List<AvailableType> getAvailableTypes() {
        return templates.findByActiveTrueAndRequestTypeNotOrderByRequestTypeAsc(COMMON).stream()
                .map(template -> new AvailableType(template.requestType(), template.displayName()))
                .toList();
    }
}
