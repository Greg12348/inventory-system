package com.libo.inventory.submission.enums;

/** PENDING 表示已提交审核，不表示库存已经扣减。 */
public enum AdjustmentStatus {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED
}
