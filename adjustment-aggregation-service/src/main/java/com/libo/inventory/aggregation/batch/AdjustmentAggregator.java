package com.libo.inventory.aggregation.batch;

import java.sql.Timestamp;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class AdjustmentAggregator {
    private final JdbcTemplate jdbc;

    AdjustmentAggregator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Summary(long storeId, long productId, long totalQuantity, long adjustmentCount) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Summary> claimAndSummarize(String batchId, Timestamp cutoff) {
        jdbc.update("""
                UPDATE approved_adjustments SET batch_id=?
                WHERE batch_id IS NULL AND processed_at < ?
                """, batchId, cutoff);
        return jdbc.query("""
                SELECT store_id, product_id, SUM(quantity) AS total_quantity, COUNT(*) AS adjustment_count
                FROM approved_adjustments WHERE batch_id=?
                GROUP BY store_id, product_id ORDER BY store_id, product_id
                """, (rs, row) -> new Summary(rs.getLong("store_id"), rs.getLong("product_id"),
                rs.getLong("total_quantity"), rs.getLong("adjustment_count")), batchId);
    }
}
