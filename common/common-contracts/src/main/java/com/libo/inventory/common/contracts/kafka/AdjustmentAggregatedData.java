package com.libo.inventory.common.contracts.kafka;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDate;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AdjustmentAggregatedData(UUID batchId, LocalDate businessDate, long storeId, long productId,
                                       long totalQuantity, long adjustmentCount) {
    public static final String EVENT_TYPE = "ADJUSTMENT_AGGREGATED";
    public static final int EVENT_VERSION = 1;
}
