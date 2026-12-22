package com.libo.inventory.submission.dto;

import com.libo.inventory.submission.enums.AdjustmentType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 员工 ID 从验证后的 Token 获取，请求只包含业务字段。 */
@Data
public class AdjustmentSubmissionRequest {
    @NotNull(message = "storeId 不能为空")
    @Positive(message = "storeId 必须大于 0")
    private Long storeId;

    @NotNull(message = "productId 不能为空")
    @Positive(message = "productId 必须大于 0")
    private Long productId;

    @NotNull(message = "requestType 不能为空")
    private AdjustmentType requestType;

    @NotNull(message = "quantity 不能为空")
    @Positive(message = "quantity 必须大于 0")
    private Integer quantity;

    @NotBlank(message = "description 不能为空")
    @Size(max = 500, message = "description 不能超过 500 字符")
    private String description;
}
