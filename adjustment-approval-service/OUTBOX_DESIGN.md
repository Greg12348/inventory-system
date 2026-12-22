# 审批双表 Outbox 与 REST 恢复设计

## 2026-12-12 决策记录

本文件保留设计阶段的决策和原计划。当前代码、配置开关及尚未执行的迁移见 [实施记录](OUTBOX_IMPLEMENTATION.md)。

### 已确认的边界

- Approval 和 Submission 保留独立 MySQL，通过 REST + OAuth2 通信。这条链路不引入 Kafka、Redis 或 XA。两个服务分别提交本地事务，目标是最终一致。
- Approval 先持久化 Manager 的决定及待执行任务。审批意图由 Approval 管理，是否真的执行成功以 Submission 提交的申请状态及 operation_id 为准。Outbox 在此保存待执行的命令。未采用由 Submission 发布审批事件或定期全量拉取历史的方案。
- 正常请求立即尝试审批。后台自动对账并修复已成功的记录。Manager 离线后，后台不得使用服务身份代替 Manager 执行新的批准或拒绝。用户目前没有前端，重新登录后**手动调用 resume**。不在登录、过滤器或 GET 请求中隐式触发审批。
- 任务和日志不得保存 Access Token、Refresh Token、授权码、客户端密钥或原始 Authorization 头。持久化 manager_id 用于归属校验，单凭 ID 不构成授权。

## 一、表结构与标识

| 标识 | 来源 | 约束与用途 |
| --- | --- | --- |
| request_id | Submission 生成的申请 UUID | 同一申请可有多次失败尝试，最多一次成功决定 |
| operation_id | Approval 在首次受理时生成的 UUID | 两张 Approval 表及 Submission 共用。重试、对账、恢复均复用，禁止改业务内容 |
| 入口幂等键 | 调用方在重复点击或响应丢失后复用 | 需要与原审批人、申请、决定和规范化原因绑定。具体请求头、保存期限与是否强制仍待定 |

### Approval 库

**approval_records** 保存业务操作及结果。沿用 id、request_id、manager_id、store_id、decision、reason、decided_at，增加唯一 operation_id、process_status、created_at、updated_at。decision 使用 APPROVED 或 REJECTED，拒绝成功对应 REJECTED + COMPLETED。初始 store_id 尚未确认时可空，decided_at 初始为空。完成时从 Submission 可信响应补齐真实门店、原因和原始决定时间。不能用重试时间覆盖决定时间。

现有 [初始化 SQL](sql/init-approval.sql) 中 request_id 全局唯一、store_id 非空、decided_at 默认当前时间，需要显式迁移。建议以条件生成列加唯一索引保证每个 request_id 最多存在一条 PROCESSING、COMPLETED 或 MANUAL_REVIEW 记录。FAILED 历史可共存，前一操作明确失败后才允许新操作。不能只按 request_id 和状态做联合唯一，否则不同有效状态仍可并存。

**outbox_tasks** 保存投递和恢复进度。id 为任务主键，operation_id 唯一并关联同库 approval_records。task_type 为 APPROVE 或 REJECT。payload 保存必要的原始业务参数。另有 task_status、retry_count、next_retry_at、last_error、locked_by、locked_until、version、created_at、updated_at。按状态和下次处理时间建立扫描索引。last_error 仅存脱敏错误类别和必要摘要。

### Submission 库

在 adjustment_submissions 增加可空 operation_id（唯一）、manager_id、decided_at。审批成功时与状态、拒绝原因、通知同事务提交。PENDING、CANCELLED 不需要审批字段。仅允许一个最终决定，因此目前不单建幂等表。保留原有申请状态机和写锁。

### 迁移注意

- Docker 初始化脚本只在空卷生效。既有 3307 和 3309 要另写版本化迁移，先检查现有记录、约束和索引，验证迁移后保留数据。不要删卷重建。
- 已有审批记录可能缺少对应 Submission 行，也可能有已处理申请缺少审批记录。先按 request_id 核对双方的状态、门店及原因。能确认匹配的历史结果再分配同一个 operation_id。无法核实的旧记录应单独列出，不能虚构审批人、时间或重新发送历史命令。历史映射细节和上线顺序待实施时确认。

## 二、正常流程和事务边界

1. Approval 验证用户令牌 A、MANAGER、approval.access、正数用户 ID、申请 UUID 和拒绝原因。识别同一次入口请求，生成或复用 operation_id。
2. **Approval 本地事务 1** 同时写 approval_records(PROCESSING) 和 outbox_tasks(PENDING)。两条记录一起提交，提交明确成功后才能调用远程服务。提交结果未知要先按稳定入口键查询，不盲目创建新操作。
3. 通过短事务原子认领任务为 EXECUTING，设置租约和版本。使用当前 Manager 有效令牌执行 Token Exchange。根据决定申请单个 scope，REST 请求携带委托令牌 B 及 `Idempotency-Key: <operation_id>`。远程调用期间不持有 Approval 数据库事务或行锁。
4. **Submission 本地事务** 验证身份、调用服务、Scope，取得申请写锁后校验实际门店。先判断同一操作是否已成功，再判断申请是否仍为 PENDING。首次成功将状态、操作 ID、实际审批人、决定时间、拒绝原因和一条通知一起提交。
5. Submission 返回原始结果，至少包含 operationId、requestId、managerId、storeId、decision、reason、decidedAt。与当前 status、rejectionDescription 等字段的兼容方式待落实。Approval 核对身份、目标申请和内容，不能只看 HTTP 200。
6. **Approval 本地事务 2** 填入确认结果和原决定时间，同时更新 COMPLETED + SUCCESS。使用预期状态和版本作条件更新，防止旧执行者覆盖新结果。两表均成功后返回 200。已可靠受理但暂时无法确认结果时建议返回 202 和 operationId，供后续查询。

## 三、幂等和并发规则

| 情况 | 处理 |
| --- | --- |
| 相同 operation_id、同一申请、同一审批人、同一决定和规范化原因 | 每次重验权限。合法重放返回原结果，保留原 decided_at，不重复通知 |
| 相同 operation_id 被用于不同申请或内容 | 拒绝并记录冲突。不同身份或门店先做权限拒绝，不泄露其他人的结果 |
| 不同 operation_id 遇到已处理、已撤回申请 | 返回 409，核对原操作归属，不能把其他操作的成功计入本次 |
| 同一 Manager 连续点击或两台设备同时恢复 | 入口幂等键、有效操作唯一约束、原子认领共同防重 |
| 两个 Manager 同时决定 | Approval 数据库唯一约束，Submission 写锁及状态机兜底 |
| Employee 撤回与审批并发 | 共用 Submission 写锁。先提交者生效，另一方得到冲突 |

拒绝原因须非空、最多 500 字符，按现有去除首尾空白的规则比较。数据库 operation_id 唯一约束还要覆盖跨申请的并发复用。禁止把所有 409 当成幂等成功。

## 四、双表状态与故障恢复

| process_status | task_status | 含义与下一步 |
| --- | --- | --- |
| PROCESSING | PENDING | 意图与任务已提交，等待首次认领 |
| PROCESSING | EXECUTING | 正在执行，有期限的租约保护 |
| PROCESSING | RETRY | 暂时不确定，等待下次对账 |
| PROCESSING | WAITING_AUTH | 需要原 Manager 的新授权，允许手动恢复 |
| COMPLETED | SUCCESS | 已核实 Submission 成功，终态 |
| FAILED | FAILED | 明确未成功且不会继续执行，可释放申请 |
| MANUAL_REVIEW | MANUAL_REVIEW | 结果冲突、长期未知或超过策略期限，暂停自动处理，保留防重约束 |

**故障案例 1，初始写入失败，已讨论。** 一张表写入失败时回滚两张表，不调用 Submission。明确未受理可返回 503。若提交瞬间断线，先用入口幂等键确认记录存在性。

**故障案例 2，本地提交后、发送前宕机，已讨论。** 任务仍在库中。服务重启后自动扫描未认领或租约过期的任务，先只读核对。Manager Token 不持久化。确认尚未执行且可继续时进入 WAITING_AUTH。前端若仍持有有效 A 可直接手动恢复，否则重新取得 A。无需长期保存原令牌。

**故障案例 3，响应丢失。** Submission 已提交但响应丢失。Approval 保留 PROCESSING，按 operation_id 查询结果。完全匹配则补齐两表并保留原审批时间，不再重复执行。

**故障案例 4，原事务尚未提交。** 一次或多次 404 均不能证明请求没有在途。建议对账接口同时携带 request_id 和 operation_id，核对申请终态与操作归属。结果未知时退避复查，不释放有效操作约束。合法恢复始终复用原操作 ID。

**故障案例 5，同一 Manager 重复点击。** 唯一约束冲突后先回滚，重新核对权限、操作归属及内容。相同请求可返回原操作进度或结果，内容冲突返回 409。

**故障案例 6，两名 Manager 竞争。** 首个成功提交有效意图者取得执行资格，另一位有门店权限的 Manager 收到 409。长期等待授权不能仅凭超时释放，需先隔离原操作的迟到请求。

**故障案例 7，已选方案 A。** Approval 的 PROCESSING 不阻止 Employee 撤回，不增加 REVIEWING。审批和撤回共用 Submission 写锁，第一个成功提交的终态生效。若已 CANCELLED，审批操作和任务均转 FAILED，无需重试或恢复。若审批先提交，撤回返回 409。

**故障案例 8，已收到 200 但最终本地提交失败或结果未知。** Approval 库恢复后先读两表。已完成则跳过，仍为 PROCESSING 且 EXECUTING 租约过期时由对账任务重新认领。核对 Submission 结果，再通过带版本条件的同一本地事务补齐 COMPLETED 和 SUCCESS。不再次审批，不重复通知。数据库不可用时不能依赖写入 RETRY 成功。

| 其他故障 | 计划处理 |
| --- | --- |
| Approval 收到成功响应后最终写库失败或宕机 | 依靠已提交任务及租约过期恢复，按案例 3 核对 |
| 明确参数错误、无权限、申请不存在或已撤回 | 区分业务拒绝与对账失败。确认本次未执行且不再执行后标 FAILED |
| 401 或 Manager 授权丢失 | 先核对结果。需要重新发起写入时等待原审批人有效授权 |
| 429、5xx、断网、超时 | 保留任务并退避，优先查询结果。只读查询失败不表示原操作失败 |
| 多实例并发对账或实例宕机 | 短事务内用 FOR UPDATE SKIP LOCKED 或条件更新认领。租约过期可接管，version 防止旧任务回写 |
| 达到重试上限、原审批人长期离线或结果不匹配 | 转人工核对，不能因重试耗尽推定失败。放弃操作前必须排除已执行或仍在执行的情况 |

扫描周期 30 秒、退避 10 秒至 15 分钟、等待授权 24 小时等只是讨论示例。最大次数、退避抖动、租约长度、授权时限及人工处理流程尚未确定。

### 故障案例 11，原 Manager 离职，已选方案 B

Submission 每张申请增加 approval_version BIGINT NOT NULL DEFAULT 0。Approval 创建操作时绑定从 Submission 取得的版本快照，随操作和任务一起持久化。首次发送、重试和 resume 均携带原值，禁止刷新旧操作的版本。operation_id 用于幂等，outbox_tasks.version 用于防止过期工作进程回写。

1. 原 Manager 无法恢复 OP001 时，由有权限的管理员发起作废。Approval 在本地事务中将两表转 MANUAL_REVIEW，递增任务 version，保留申请占用并持久化作废意图。停止普通重试和 resume。
2. Approval 通过独立写权限调用 Submission 内部作废接口，携带 requestId、operationId 和 expectedVersion。只读对账凭证无权作废。Submission 与审批、撤回共用同一申请行写锁。仅当申请仍为 PENDING 且版本匹配时递增版本，保持 PENDING。重复调用不得再次递增。
3. 审批写入也必须持有该锁。先核对已提交的幂等结果，再对新写入强制检查版本和 PENDING 状态。缺失版本不得执行。作废先提交时，迟到的 OP001 版本 0 返回 409。若 OP001 已先提交，Approval 核对结果后补齐 COMPLETED 和 SUCCESS。
4. 作废响应丢失时保留占用，按原参数重试作废或查询申请权威状态和版本。仅凭操作查询 404 不能释放。确认仍为 PENDING 且版本已超过原值后，在 Approval 同一事务内将旧记录和任务均标 FAILED，释放唯一占用。新 Manager 才能以新版本创建 OP002，自行决定批准或拒绝。若已撤回或其他操作已完成，核实后结束旧操作，不再开放审批。结果不明时继续人工核对。

验收覆盖旧请求迟到、旧审批先提交、作废响应丢失、重复作废以及作废后本地提交失败。验证旧操作不能覆盖新决定或重复通知。

## 五、认证和恢复接口

| 入口 | 调用身份 | 约定 |
| --- | --- | --- |
| 已有 POST /api/approvals/{requestId}/approve 或 /deny | Manager 令牌 A | Approval 换取 B，向 Submission 调用 approve 或 reject。后续增加操作 ID |
| 拟增 GET /internal/adjustment-operations/{operationId} | Approval 的 Client Credentials | 仅 submission.operations.read，查询结果。不得使用此令牌执行审批 |
| 拟增 GET /api/approvals/operations/{operationId} | 原 Manager | 校验归属和当前门店权限，返回操作状态。未确认门店时不得泄露其他门店信息 |
| 已有占位 POST /api/approvals/operations/resume | 原 Manager 的有效 A，无请求体 | Outbox 完成后才实现，手动触发本人 WAITING_AUTH 任务 |

Scheduler 只做服务身份查询和本地修复，不代替 Manager 重发命令。Auth 目前没有 Client Credentials grant，需限制服务 scope 和目标 audience。Submission 对账路由单独验证服务身份，不能让服务令牌冒充 Manager 或放宽业务接口。

**resume 后续实现约束**：只处理当前 sub 的 WAITING_AUTH 任务，逐条原子认领。先查真实结果，已完成则补齐；确认仍可执行时重验角色、门店、有效期限及原操作内容。使用新的 Token Exchange 和原 operation_id，不能改决定或拒绝原因。已撤回、其他操作已完成、权限变更、未知结果分别按上表处理。重复调用、并发登录不能新增审批记录或通知。批量返回结构、分页及部分失败表达待定。

## 六、实施顺序与验收

以下均为待办，当前 501 占位不代表恢复能力完成。

1. Approval 双表建模与存量迁移，验证唯一约束、历史保留和失败后重新受理。
2. Submission 增加 operation_id、manager_id、decided_at 及操作唯一约束。两端按案例 11 增加审批版本和快照。
3. Submission 实现幂等重放、冲突处理、权限复核、写锁和通知同事务。
4. Submission 增加只读操作查询，未完成鉴权前保持关闭。
5. Auth 增加受限 Client Credentials，联调只读对账；验证普通 Manager、Employee 和错误 Scope 均不能使用内部接口。
6. Approval 实现两次独立本地事务及条件更新，验证第二张表写入失败时第一张表回滚。
7. 改造 approve、deny 主流程，传递原 operation_id，区分 200、202、明确失败和未知结果。
8. 完成 Manager 操作状态查询。
9. 实现定时对账、退避、错误分类和人工核对状态。按案例 11 实现受限作废接口及恢复流程。
10. 完成多实例认领、租约接管及过期写入防护。调度器未具备防重前不启用多实例执行。
11. **Outbox 就绪后**补完现有手动 resume API，验证同一 Manager 重登、跨用户、授权变化、并发恢复与重复提交。
12. 用隔离 Docker MySQL 做端到端故障注入，覆盖提交前后宕机、响应丢失、重复通知、撤回竞争、令牌过期及恢复。逐项对比测试前后状态。按用户要求更新 Postman 及清理逻辑，遵循 [测试原则](PROJECT_CONTEXT.md)。
