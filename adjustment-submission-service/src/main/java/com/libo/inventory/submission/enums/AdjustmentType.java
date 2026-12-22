package com.libo.inventory.submission.enums;

/** 库存扣减原因；quantity 始终传正数。 */
public enum AdjustmentType {
    MISSING, // 盘点缺失，原因不明
    DAMAGE, // 商品破损
    EXPIRED, // 已过有效期
    SPOILAGE, // 未过期但已变质
    THEFT, // 已确认盗损
    OTHER // 其他，需在 description 说明
}
