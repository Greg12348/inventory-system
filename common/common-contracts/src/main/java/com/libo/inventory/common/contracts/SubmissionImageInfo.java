package com.libo.inventory.common.contracts;

import java.util.UUID;

/** Public metadata only. Never expose the private object key. */
public record SubmissionImageInfo(UUID id, String fileName, String contentType, long fileSize, int displayOrder) {}
