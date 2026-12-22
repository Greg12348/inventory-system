package com.libo.inventory.submission.mongo.repository;

import com.libo.inventory.submission.mongo.document.AdjustmentDetails;
import org.springframework.data.repository.Repository;

import java.util.Optional;

public interface AdjustmentDetailsRepository extends Repository<AdjustmentDetails, String> {
    Optional<AdjustmentDetails> findById(String requestId);

    // A duplicate ID must be checked against the original document, never overwritten.
    <S extends AdjustmentDetails> S insert(S details);
}
