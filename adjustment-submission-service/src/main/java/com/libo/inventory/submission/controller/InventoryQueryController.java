package com.libo.inventory.submission.controller;

import com.libo.inventory.submission.dto.InventoryResponse;
import com.libo.inventory.submission.service.InventoryQueryService;
import lombok.RequiredArgsConstructor;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/products")
@RequiredArgsConstructor
public class InventoryQueryController {
    private final InventoryQueryService inventoryQueryService;

    @GetMapping("/{productId}/inventory")
    public InventoryResponse getProductById(
            @PathVariable("storeId") @Positive(message = "storeId 必须大于 0") Long storeId,
            @PathVariable("productId") @Positive(message = "productId 必须大于 0") Long productId) {
        return inventoryQueryService.getProductById(storeId, productId);
    }
}
