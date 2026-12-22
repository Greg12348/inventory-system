package com.libo.inventory.submission.mongo.repository;

import com.libo.inventory.submission.mongo.document.AdjustmentTemplate;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

public interface AdjustmentTemplateRepository extends Repository<AdjustmentTemplate, String> {
    Optional<AdjustmentTemplate> findByRequestTypeAndActiveTrue(String requestType);

    Optional<AdjustmentTemplate> findByRequestTypeAndVersion(String requestType, int version);

    List<AdjustmentTemplate> findByActiveTrueAndRequestTypeNotOrderByRequestTypeAsc(String excludedType);
}
