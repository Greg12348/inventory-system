# MySQL 待审批列表索引性能对比

TODO，尚未测试。简历草稿中的查询耗时降低 45% 为待验证值，最终按实测结果填写。

测试对象为 Submission 的 Spring Data JPA 分页查询 `findByStatusAndStoreIdIn`，筛选 PENDING 和经理负责的门店，按提交时间、ID 降序排列。该结果仅用于描述这条 MySQL 查询，不能归因于 JdbcTemplate。

- [ ] 采集实际生成的 SQL 和参数。记录 MySQL 版本、总行数、待审批比例、门店范围、页码与每页条数。
- [ ] 在隔离测试库使用同一份数据，分别排除和启用[复合索引](../adjustment-submission-service/sql/add-pending-index.sql) `idx_submission_status_time`。保持其他索引和参数一致，核对结果及顺序相同。
- [ ] 用 `EXPLAIN ANALYZE` 对比实际索引选择、扫描行数和排序。预热后交替执行两组普通查询各至少 30 次，分别记录中位耗时和 P95。分页计数查询单独记录。
- [ ] 按（优化前中位耗时 − 优化后中位耗时）÷ 优化前中位耗时 × 100% 计算降幅。记录原始耗时和实测百分比，更新简历。若无改善，保留结果并分析原因。
