# 审批 Outbox 实施记录

## Kafka 审批成功事件（第 6 步）

正常批准与对账确认均通过 `finish()` 写入事件。Kafka 表写入失败时本地完成状态一起回滚，Submission 已完成的决定由对账恢复。上线前核对仍未完成的旧审批，缺少 v3 快照字段会阻止批准收尾，需要先核实对应申请版本和原始数据。调度开关仅控制投递。

新库使用最新的 `sql/init-approval.sql`。已有库按当前版本依次补齐 v2、`sql/v3-adjustment-snapshot.sql` 和 `sql/v4-kafka-outbox.sql`，不回填历史事件。下方原有的数据库迁移表仅涵盖 v2。

后续接入时，仅在确认批准成功的本地事务中插入事件。每个 operation_id 最多一条，payload 保存完整事件，重试沿用原 eventId。默认 PENDING 立即可投递。领取时切换为 SENDING，清空 next_retry_at，设置租约并递增 version。超时重领需更新租约和版本，回写时核对持有者及版本。离开 SENDING 时清空租约。可重试失败回到 PENDING 并设置下次时间，耗尽重试进入 FAILED。仅在 Kafka 确认后转 SENT 并填写 published_at。数据库唯一键不能消除 Kafka 重复投递。

Approval 模块 23 项常规测试通过。另有 [第 7 步隔离联调记录](../KAFKA_HANDOFF.md)，使用真实 MySQL 新库和 Kafka。旧库迁移仍需单独验证。

## 数据库边界

新建空库使用各服务初始化脚本，Auth 的 dev 初始化会给 approval-service 增加只读 scope。已有 MySQL 卷不会重复执行初始化脚本。对原版库先核对 SHOW CREATE TABLE、备份和停写，再分别在对应实例执行以下一次性变更。MySQL DDL 会隐式提交，若中途失败，应先核对实际结构。

| 实例 | 旧库迁移脚本 | 改动 |
| --- | --- | --- |
| 3308 auth | [v2-approval-scopes.sql](../auth-service/sql/v2-approval-scopes.sql) | 对账权限和可选的两项管理注册 |
| 3307 submission | [v2-approval.sql](../adjustment-submission-service/sql/v2-approval.sql) | 唯一操作 ID、审批人、决定时间和审批版本 |
| 3309 approval | [v2-outbox.sql](sql/v2-outbox.sql) | 替换旧申请唯一索引，保留历史行，新增任务表 |

旧的审批记录保留时间和原 ID，按已完成历史保留占用。脚本末尾列出无操作 ID 的历史记录，需跨库按申请、门店、结果和原因核对。缺失及不匹配项应单独处理，不生成推测的操作 ID，不重放。新代码要求 Submission 返回版本，旧代码也不能满足新写接口的强制请求头，因此需要协调升级 Auth、Submission 和 Approval。

## 请求与结果

- Manager 继续调用 POST /api/approvals/{requestId}/approve 或 /deny。建议发送稳定的 Idempotency-Key，允许 1 到 128 个字母、数字、点、冒号、下划线或连字符。兼容老客户端时可省略，服务会生成随机键。省略后若响应丢失，客户端无法通过原键取回结果，申请上的唯一约束仍然有效。
- 先以委托的 pending.read 权限读取申请快照并确认门店，再创建记录和任务。快照不可用时尚未受理新请求。业务记录保存不可变决定、原因和版本，任务通过 operation_id 引用原始数据，无重复 payload。只有外发到 Submission 的请求使用 operation_id 作为 Idempotency-Key，同时携带固定 Approval-Version。
- HTTP 200 表示确认完成，202 表示仍待核实或人工处理，409 表示内容冲突或明确失败。受理后响应带 operationId 和 Location。GET /api/approvals/operations/{id} 仅允许原审批人且仍具门店权限。decision 是审批意图，status 只有成功后才表示实际决定。明确的拒绝申请属于 COMPLETED / SUCCESS。
- Scheduler 每 30 秒扫描最多 50 条，以条件更新竞争 30 秒租约，租约外的旧版本不能提交。后台只调用 GET /internal/adjustment-requests/{id}/operations/{op}。已提交且匹配时补齐结果。申请仍待审且版本相同时保留占用，转 WAITING_AUTH，每 5 分钟继续只读核对。404 和超时走退避，连续 10 次失败转人工。任务不保存任何令牌。
- POST /api/approvals/operations/resume 默认返回 501。设置 APPROVAL_RESUME_ENABLED=true 后由本人携带有效令牌手动调用，无请求体。一次最多处理 20 条本人当前门店的 WAITING_AUTH，重新检查结果和授权，复用原操作 ID、版本和内容。返回每条的进度。登录和 GET 不触发业务写入。
- 每天 03:00 分批清理匹配终态的任务，每批 500 条，每轮最多 20 批。默认成功 30 天，失败 90 天，可通过 approval.cleanup.success-days、approval.cleanup.failure-days 调整。approval.cleanup.cron 设为单个减号可关闭清理。历史审批记录保留，清理后查询中的 taskStatus 可为空。

## 原审批人离职

默认不设置管理员凭证。可选注册 SQL 需要在 Auth 库会话中设置 @admin_hash 和 @invalidator_hash，分别使用与 Auth PasswordEncoder 兼容的独立高强度密钥哈希。无变量时跳过注册。新库也需单独配置此可选功能。管理员持有 approval-admin 密钥，仅 Approval 配置 APPROVAL_INVALIDATOR_SECRET，调度器只使用 approval-service 的查询授权。

1. 管理员以 approval-admin 的 Client Credentials 申请 approval.operations.invalidate，调用 POST /api/approvals/operations/{id}/invalidate。普通 Manager 无权使用。
2. Approval 取得 approval-invalidator 的 submission.operations.invalidate 令牌，在本地冻结操作并保存作废意图，随后请求 Submission 作废原申请版本。若原操作已成功则补齐成功，若已撤回或旧版本已失效则结束旧操作。
3. 响应丢失或本地收尾失败时保持冻结，由管理员重复同一个操作地址核对。重复请求始终使用原版本，不能使下一代申请再次作废。冻结中返回 202，未配置作废凭证时返回 503。

## 测试约定

优先使用隔离的三个临时 MySQL。所有分支包括中途失败均在 finally 里停止本次写入和调度，按本轮 request_id 查出全部 operation_id，依次清理 outbox_tasks、approval_records、notifications（submission_id）、adjustment_submissions（id）。删除 0 行正常。恢复已有数据并对照基线，包含 Auth 授权和启动前的进程状态。旧 Postman 不涵盖双表清理。此次未增加绕开业务权限的删除端点。
