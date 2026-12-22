package com.libo.inventory.submission.repository;

import com.libo.inventory.common.storage.ConditionalOnImageStorageEnabled;
import com.libo.inventory.submission.entity.SubmissionImage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

@ConditionalOnImageStorageEnabled
public interface SubmissionImageRepository extends JpaRepository<SubmissionImage, UUID> {
    List<SubmissionImage> findBySubmission_IdOrderByDisplayOrderAsc(UUID submissionId);

}
