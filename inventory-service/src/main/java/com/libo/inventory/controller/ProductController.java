package com.libo.inventory.controller;

import com.libo.inventory.dto.StoreProductResponse;
import com.libo.inventory.exception.InventoryNotFoundException;
import jakarta.validation.constraints.Positive;
import com.libo.inventory.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    @GetMapping("/{productId}")
    public ResponseEntity<StoreProductResponse> getProductById(
            @PathVariable("storeId") @Positive(message = "storeId 必须大于 0") Long storeId,
            @PathVariable("productId") @Positive(message = "productId 必须大于 0") Long productId) {
        StoreProductResponse response = productService.getProductById(storeId, productId)
                .orElseThrow(() -> new InventoryNotFoundException(storeId, productId));
        return ResponseEntity.ok(response);
    }
}
