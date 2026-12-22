package com.libo.inventory.submission.controller;

import com.libo.inventory.common.storage.ConditionalOnImageStorageEnabled;
import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.service.SubmissionImageService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@ConditionalOnImageStorageEnabled
@RequiredArgsConstructor
public class SubmissionImageController {
    private final SubmissionImageService service;

    @PostMapping(path = "/api/adjustment-requests", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AdjustmentSubmissionResponse submit(
            @Valid @RequestPart("request") AdjustmentSubmissionRequest request,
            @RequestPart(value = "images", required = false) List<MultipartFile> images) {
        return service.submit(request, images == null ? List.of() : images);
    }
}
