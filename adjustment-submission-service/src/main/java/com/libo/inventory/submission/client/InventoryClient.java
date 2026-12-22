package com.libo.inventory.submission.client;

import com.libo.inventory.submission.dto.InventoryResponse;

/** 定义库存查询契约，具体 HTTP 调用放在 client.impl 中。 */
public interface InventoryClient {
    InventoryResponse getProductById(Long storeId, Long productId);
}
