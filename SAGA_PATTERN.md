# Saga Pattern 与库存调整的一致性讨论记录

**最终决定**　对已批准的 Adjustment，职责止于该申请被纳入成功完成的夜间汇总批次。保留现有的审批对账、Transactional Outbox、幂等消费和批次恢复机制。暂不新增 Saga 编排器、反向补偿接口或独立的状态追踪服务。DLQ 由人工处理，Jaeger 留到 Monitor 阶段。

## 1. 一笔 Adjustment 到哪里算完成？

最初讨论过三个终点。先考虑了 Inventory 更新库存成功，随后把范围缩小到汇总消息收到 Kafka Broker 确认，最后确定以 **Aggregation 完成汇总** 为准。汇总后的 Kafka 投递和 Inventory 入账由下游负责。

~~~text
员工提交申请 → Submission 保存 PENDING
经理批准 → Approval 记录审批意图，调用 Submission
         → Submission 确认 APPROVED
         → Approval 完成审批并写入 Kafka Outbox
         → Kafka 承接批准事件
         → Aggregation 保存 approved_adjustments 明细
         → Nightly Batch 按门店和商品汇总，提交批次事务
           ↑ 本次职责终点
         → 汇总事件投递 → Inventory 更新库存
~~~

| 看到的状态 | 能确认什么 | 还不能确认什么 |
| --- | --- | --- |
| Approval 的审批记录为 COMPLETED | 审批决定已确认，还要看决定是批准还是拒绝 | 批准事件是否已被消费 |
| Approval 的 Kafka Outbox 为 SENT | 发布方已收到 Kafka 确认并写回状态 | Aggregation 是否保存明细 |
| Aggregation 已有申请明细，batch_id 为空 | 已接收，尚未关联批次 | 是否已汇总 |
| 该申请的 batch_id 对应 COMPLETED 批次 | 该申请已完成本次职责范围内的处理 | 下游是否已收到汇总消息或更新库存 |

经理明确拒绝申请也是一次成功完成的审批操作。此时 Submission 为 REJECTED，流程在审批阶段结束，无需等待批准事件或汇总。

## 2. 已经有一部分 Saga 能力，还要补什么？

Saga 关注跨服务的多个本地事务如何协作，以及后续步骤无法完成时如何处理先前已经生效的业务操作。先找出需要撤销的业务影响，再决定是否需要补偿。

- **编排式（Orchestration）** 由协调者决定下一步、管理进度和触发补偿。当前 Approval 协调一次审批请求与结果核实，没有统一协调从提交到夜间汇总的完整流程。
- **事件驱动式（Choreography）** 由服务根据事件推进各自的本地事务。Approval 发布批准事件、Aggregation 独立消费，符合这种协作方式。

当前项目可以准确描述为**基于本地事务、Outbox、事件驱动和对账的最终一致性方案**。有这些机制并不意味着已经实现完整的 Saga 补偿流程。本次没有识别出必须自动撤销已确认审批决定的业务规则。

## 3. Submission 已批准，Approval 收尾失败，要撤销吗？

假设经理批准一笔数量为 10 的申请。Submission 已经提交 APPROVED，Approval 在写入本地完成状态时数据库宕机。两边暂时看到不同的状态。

| 方案 | 做法 | 讨论结论 |
| --- | --- | --- |
| 反向补偿（Backward Recovery） | 新增业务操作，将已批准的申请恢复为 PENDING | 会改变经理已经作出的决定，还要处理重新审批和可能已经传播的事件。本场景不采用 |
| 向前恢复（Forward Recovery） | 数据库恢复后按原操作核对 Submission，结果匹配就补齐本地记录和批准事件 | 沿用现有实现，保留已生效的审批决定 |

[ApprovalRecordRepository](adjustment-approval-service/src/main/java/com/libo/inventory/approval/repository/ApprovalRecordRepository.java) 的 `finish()` 在同一个本地事务中更新审批记录和操作任务。确认批准时还会写入 Kafka Outbox。写入事件失败会让本次本地收尾一起回滚，后续可根据 Submission 的结果恢复。

这里涉及两种任务。`outbox_tasks` 跟踪审批操作与 Submission 对账，`kafka_outbox_events` 负责批准事件投递。对账恢复审批后，事件仍需由发布任务投递。

## 4. Submission 拒绝操作或调用超时，怎么处理？

讨论中曾把“调用被拒绝”简化成“直接标记失败”。核对 [AdjustmentApprovalService](adjustment-approval-service/src/main/java/com/libo/inventory/approval/service/AdjustmentApprovalService.java) 后，实际处理要考虑此前的请求是否可能已经提交。

| 场景 | 当前处理 |
| --- | --- |
| Approval 初次保存失败 | 本地事务回滚，尚未发出审批写请求 |
| 审批写请求返回 409 | 查询 Submission 的实际状态，核对原操作 |
| 审批写请求返回 400、403、404 | 转 MANUAL_REVIEW，保留申请占用，避免此前在途请求仍可能成功时又接受新审批 |
| 超时或结果未知 | 后台按原 operationId 只读对账。连续核对失败达到上限后转人工 |
| 原申请仍为相同版本的 PENDING | 后台进入 WAITING_AUTH。启用恢复功能后，由原审批人重新授权，沿用原操作 ID、版本和决定 |
| 核实原版本已作废、申请已撤回或由其他操作完成 | 原操作转 FAILED，释放唯一占用。能否再次审批仍取决于 Submission 的业务状态 |
| 原操作已经成功且决定匹配 | 补齐本地成功状态，批准时写入事件 |
| 原操作的决定或快照冲突 | 转人工核查，避免用不一致的数据完成审批 |

[Approval 表定义](adjustment-approval-service/sql/init-approval.sql) 对非 FAILED 记录保留唯一占用。已有的管理员作废能力用于处理未决操作，原操作已经成功时会核实并补齐结果。授权和恢复入口见 [审批 Outbox 实施记录](adjustment-approval-service/OUTBOX_IMPLEMENTATION.md)。

## 5. 同一批合并多笔申请，如何确认某一笔已完成？

以同一门店、同一商品的三笔申请为例，以下 ID 均为简写。

~~~text
申请 A（10） ─┐
申请 B（20） ─┼─ 批次 X，门店 1，商品 101 → 总量 35，明细 3 条
申请 C（ 5） ─┘
~~~

[AdjustmentAggregator](adjustment-aggregation-service/src/main/java/com/libo/inventory/aggregation/batch/AdjustmentAggregator.java) 选取尚未分批且 `processed_at < cutoff` 的明细，写入批次 ID，再按门店和商品分组。因此，即使昨晚的批次已完成，截止时间后才消费入库的申请仍可能要等下一批。

只想确认申请 B 是否已完成汇总时，可以在 Aggregation 库执行以下只读查询，将 `?` 绑定到实际 requestId。

~~~sql
SELECT a.request_id, a.operation_id, a.event_id, a.batch_id,
       a.store_id, a.product_id, b.business_date, b.status AS batch_status
FROM approved_adjustments a
LEFT JOIN aggregation_batches b ON b.batch_id = a.batch_id
WHERE a.request_id = ?;
~~~

查不到行时，只能确认当前库里没有这条明细。需要结合上游投递、消费进度和 DLQ 排查。查到行且关联批次为 COMPLETED，即达到本次终点。若要定位该笔所属的汇总结果，可使用 `batch_id + store_id + product_id`，因为同一批次可以包含多个商品组。

[NightlyBatchService](adjustment-aggregation-service/src/main/java/com/libo/inventory/aggregation/batch/NightlyBatchService.java) 将明细分批、保存汇总 Outbox 和标记批次完成放在同一事务。汇总 Outbox **写库失败**会回滚本次处理，失败批次可在后续运行时恢复。事务提交后，汇总消息**发往 Kafka 失败**属于后续投递问题，不要求重新汇总或撤销审批。

## 6. Outbox 已经重试，为什么还讨论跨服务对账？

两种故障发生在不同环节。

| 情况 | 谁能发现 | 当前决定 |
| --- | --- | --- |
| Approval 发布一直未获确认 | [OutboxDispatcher](common/common-kafka/src/main/java/com/libo/inventory/common/kafka/outbox/OutboxDispatcher.java) 自动重试，耗尽后标记 FAILED | 保留失败记录，自动转人工流程仍为 TODO。未获确认时实际投递结果可能未知 |
| Approval 已记录 SENT，但 Aggregation 处理失败 | 消费端错误处理器和死信 Topic | DLQ 交给人工处理，Approval 不因消费失败自动重发 |
| Aggregation 已接收，仍未参与汇总 | 可通过明细、截止时间和批次状态核查 | 先区分正常等待下一批和批次故障，沿用批次恢复机制 |

讨论过每天核对“已发送但未接收”和“应入批但未汇总”的记录。本阶段不新增跨服务定时对账。**已有的 Approval 与 Submission 审批对账继续保留。** 人工处理 DLQ 只能覆盖进入死信 Topic 的消息，无法自动发现所有缺失或延迟。

### 什么情况下进入 DLQ？

[DeadLetterHandlers](common/common-kafka/src/main/java/com/libo/inventory/common/kafka/delivery/DeadLetterHandlers.java) 将批准事件的消费异常分为两类。死信 Topic 为 `inventory.adjustment.approved.dlt`。

- JSON 解析失败、参数校验失败、事件内容冲突直接转死信。例如同一 eventId 第一次数量为 10，第二次变成 20。内容完全一致的重复投递走幂等处理。
- 其他可重试异常，例如临时数据库故障，按配置等待 1、2、4 秒后重试，仍失败再转死信。重平衡可能影响实际尝试次数。
- 死信发布失败时保留源消息待处理。消费服务停机或消息积压本身不会直接触发死信。

更详细的 Kafka 故障案例见 [Kafka 讨论记录](KAFKA_CORNER_CASES.md)。

## 7. 使用 Jaeger 后，还需要独立的状态追踪服务吗？

讨论过按 requestId 提供统一查询接口，展示提交、审批、发布、接收和入批进度。现阶段保留各服务的持久化记录，按需关联查询。未新增 Tracking API 或独立服务。

后续在 Monitor 阶段评估 OpenTelemetry 和 Jaeger。HTTP 调用、Kafka 生产和消费可通过 Trace Context 关联。由于 Outbox 调度发生在原 HTTP 请求结束后，需要考虑保存并恢复上下文。多笔申请合并为一批时，可评估用 Span Links 关联多条上游链路。

Trace 用于排查调用耗时和异常。业务完成依据仍是申请明细和批次提交结果，不能仅凭某条 Trace 的存在或缺失判断。

## 8. 哪些决定留到以后？

| 事项 | 处理决定 |
| --- | --- |
| 已确认审批后的技术故障 | 优先向前恢复，不自动撤销经理决定 |
| Outbox 重试耗尽 | 保留 FAILED 和人工处理 TODO |
| Aggregation 死信 | 人工处理，本次不增加自动重放或恢复流程 |
| 技术链路追踪 | Monitor 阶段再讨论 Jaeger、Kafka 和跨夜批次关联 |
| 汇总后的消息投递和库存生效 | 超出本次职责边界，无需等待 Inventory 成功回执 |
| 新增 Saga 组件 | 暂不引入。若将来要求撤销已生效的业务结果，再明确补偿权限、幂等和审计规则 |
