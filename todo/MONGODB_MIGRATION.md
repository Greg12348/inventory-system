# 库存调整凭证与 MongoDB 迁移方案

**已停止，保留供参考。** 后续探索进行到 Stage 3.9，最终决定继续使用 MySQL。当前状态和保留范围见[双数据库方案决策记录](../MONGODB_DECISION.md)。以下为 2026-12-17 的原始讨论。

## 1. 哪些业务变化值得迁移

目前 Submission 的 [adjustment_submissions 表](../adjustment-submission-service/sql/init-submissions.sql) 每条申请对应一个商品。六种调整原因共用固定字段，员工可在 `description` 中填写最多 500 个字符。Approval 保存[固定字段快照](../adjustment-approval-service/sql/v3-adjustment-snapshot.sql)。

假设公司要求按原因收集、校验并查询以下凭证：

| 原因 | 示例字段 | 查询或审核场景 |
|---|---|---|
| DAMAGE | 损坏类型、严重程度、照片引用数组 | 经理核查严重损坏的现场照片 |
| EXPIRED | 批次、到期日、供应商 | 按供应商和批次查找过期商品 |
| THEFT | 报警编号、目击者列表、调查状态 | 按报警编号追溯申请 |
| SPOILAGE | 温度、湿度、检测报告引用 | 检查变质时的存储条件 |

例如，把“批次 B001，供应商 ABC”写进描述，难以可靠校验批次是否缺失，也难以准确按供应商查询。给主表逐项加列会产生大量仅部分类型需要的字段。类型少且稳定时可使用 MySQL 子表，扩展字段少时也可使用 MySQL JSON。若凭证结构频繁变化，且经常整份读取嵌套信息，再考虑文档存储。

## 2. 目标架构与边界

| 服务 | 目标数据库 | 职责 |
|---|---|---|
| Submission | MongoDB | 原始申请、状态、按类型组织的 evidence、通知 |
| Approval | MongoDB，取决于审计需求 | 审批记录、独立的不可变凭证快照、Kafka Outbox |
| Auth | 保留 MySQL | 用户、角色和授权 |
| Aggregation | 保留 MySQL | 去重、汇总和批次管理 |
| Inventory | 保留 MySQL | 商品和门店库存 |

若经理仅需查看凭证，**只迁移 Submission**，Approval 通过 REST API 读取凭证，沿用 MySQL 固定字段快照。若审计人员还必须独立还原经理当时看到的内容，建议同时迁移 Approval。两项需求都成立时，采用上表的双服务迁移方案。各服务独立管理自己的数据库，不直接访问对方的集合。

凭证按类型校验，照片、PDF 等文件可放在对象存储中。若要求可追溯，快照应记录不可变的对象版本并保证原文件保留。Aggregation 只需要原有业务字段，保持 [Kafka 审批事件](../common/common-contracts/src/main/java/com/libo/inventory/common/contracts/kafka/AdjustmentApprovedData.java) 不变，避免传播照片或目击者信息。

## 3. 两个数据库如何保持一致

两个服务分别保存原始申请和审批事实，无需逐字段同步。建议审批请求携带经理查看的申请版本。Submission 按版本和待审批状态进行条件更新，内容已变化时要求重新审核。Approval 按本次操作保存对应版本的快照，后续编辑不能覆盖历史。

例如，Submission 已批准，Approval 在本地落库前宕机。无论两边使用 MySQL 还是 MongoDB，都可能出现这个窗口。需要凭相同的操作 ID 恢复原审批结果及对应版本的凭证，重试或对账补齐记录。不能用当前最新凭证代替历史版本。

Approval 本地的审批结果、快照和待发送事件必须原子写入。若分集合保存，计划采用支持事务的 MongoDB 副本集。提交后再触发 Kafka 发送，保留定时补发和消费端去重。Outbox 只保障本地提交后的消息交付，无法单独修复上述跨服务中断。

## 4. 迁移与验收 TODO

- [ ] 确认凭证类型、必填字段、查询维度、附件权限和保留期，决定迁移一个还是两个服务。
- [ ] 为 Submission 设计 Spring Data MongoDB 文档、类型校验、待审批查询索引、操作 ID 唯一约束和通知去重，验证并发审批只能成功一次。
- [ ] 如迁移 Approval，适配现有 JDBC Outbox，保留[事件表](../adjustment-approval-service/sql/v4-kafka-outbox.sql)中的事件 ID、操作唯一性、发送状态、租约和重试语义。保留 Aggregation 的 JDBC 实现。
- [ ] 演练备份、停写、迁移和回滚。核对申请、通知、审批记录及未发送事件。历史凭证缺失时明确标记，禁止凭空补造或重发已发布事件。
- [ ] 验证凭证校验、版本冲突、历史快照还原、宕机恢复、重复发送去重及原有 Kafka 汇总链路。

## 5. 凭证字段演进与维护成本

假设失窃申请从下月起必须填写报警编号。若 MySQL 为每个凭证字段单独建列，需要增加可空列、维护迁移脚本、协调各环境的部署顺序并准备回滚方案。旧记录可以保留空值。当前系统只保存文字描述，尚未采用这种逐字段建列的设计。

采用 MongoDB 嵌套文档时，可让两个版本的凭证共存：

```json
[
  {"requestType":"THEFT","schemaVersion":1,"evidence":{"location":"Warehouse A"}},
  {"requestType":"THEFT","schemaVersion":2,"evidence":{"location":"Warehouse A","policeReportNumber":"P12345"}}
]
```

应用读取旧记录时允许缺少报警编号，对新版申请校验必填项。若集合校验规则允许新增字段，且无需回填或新增索引，这次发布可省去数据库迁移。仍要维护读写兼容、业务校验和测试，并保证旧审批快照可读。MySQL JSON 也能提供类似的灵活性，评估时应纳入比较。

### 量化与简历草稿

假设一年新增 20 个凭证字段，按相同发布批次，逐字段建列方案需要 15 次数据库结构迁移，文档方案需要 3 次，降幅为 (15 − 3) ÷ 15 = 80%。该比例只衡量迁移次数，不能推算维护工时或费用。新增字段数和支持的调整类型数是两个独立指标。

- [ ] 用同一组需求和发布批次对比固定列、MySQL JSON 和 MongoDB。按需要变更数据库结构的发布批次计数，纳入索引和集合校验规则变更，同一批次跨环境执行只计一次。另记回填和应用兼容成本。
- [ ] 当前有 6 种调整类型。下方 20 种和 80% 均为假设值。实现文档版本管理和审批快照后，核对已验证的类型数和迁移记录，再替换简历数据。

```latex
\resumeItem{Modeled evidence for \textbf{20} inventory adjustment types
    using \textbf{MongoDB} and \textbf{Spring Data MongoDB},
    preserving historical approval snapshots with versioned embedded
    documents and reducing schema migrations by \textbf{80\%}
    compared with a fixed-column design.}
```
