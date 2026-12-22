# adjustment-approval-service Codex 记录

## 2026-12-12 继续工作前先读

**双表 Outbox 代码已写入，尚未编译、测试或迁移。** 先读 [实施记录](OUTBOX_IMPLEMENTATION.md)。等待用户指挥验证，resume 仍默认关闭。

### 当前运行环境

| 服务 | HTTP | Docker Compose 服务 | 本地 MySQL |
| --- | --- | --- | --- |
| Auth | 8085，dev | auth-mysql | 3308/auth |
| Submission | 8081 | submission-requests-mysql | 3307/submission |
| Approval | 8082 | approval-mysql | 3309/approval |
| Inventory | 8084 | mysql | 3306/inventory |

在项目根目录运行 `docker compose ps` 检查状态。已有容器用 `docker compose start`，首次按需运行 `docker compose up -d --wait auth-mysql submission-requests-mysql approval-mysql`。不用删除数据卷。依次启动 Auth、Submission、Approval。审批不依赖 Inventory 或 Aggregation。配置见 [README](README.md)、[Auth 记录](../auth-service/PROJECT_CONTEXT.md) 和 [Submission 记录](../adjustment-submission-service/PROJECT_CONTEXT.md)。

### 已实现的调用链

1. Manager 用授权码 + PKCE 登录，访问令牌 A 的受众是 approval-service。Approval 的 SecurityConfig 同时要求 MANAGER 和 approval.access。manager2001 属于门店 1，manager2002 属于门店 2。
2. AdjustmentApprovalController 调用 AdjustmentApprovalService。SubmissionTokenExchange 用服务凭证和 A 向 Auth 换取委托令牌 B。每次仅申请一个操作权限。SubmissionClient 仅将 B 发给 Submission，不将服务凭证或 B 返回前端。
3. Submission 校验服务、用户、Scope 和门店。批准或拒绝时对申请加悲观写锁，更新状态并给原申请人创建通知，共享本地事务。当前不调整实际库存。
4. 先读快照并提交 Approval 双表，再发出审批请求。根据 Submission 的操作 ID、门店、审批人、原始时间、版本和决定收尾。失联时由只读服务凭证对账。

| Approval 路由，前缀 /api/approvals | Submission 路由，前缀 /api/adjustment-requests | 当前行为 |
| --- | --- | --- |
| GET /pending | GET /pending | storeId 可选，page 默认 0，size 默认 20、最大 100。返回 principalName、items 和分页字段 |
| POST /{requestId}/approve | POST /{requestId}/approve | 无请求体，成功为 APPROVED |
| POST /{requestId}/deny | POST /{requestId}/reject | description 非空且最多 500 字符，成功为 REJECTED |
| POST /operations/resume | 对账后按需重发 | 默认 501，显式启用后仅限本人手动调用 |
| GET /operations/{id} | 无 | 原审批人查询 |
| POST /operations/{id}/invalidate | 内部作废接口 | 专用管理员凭证 |

未登录或无效令牌返回 401，权限不足或跨店返回 403，参数非法返回 400，申请不存在返回 404，已处理返回 409。不确定结果保留占用并返回 202，尚无历史列表接口。

### 验证记录与长期测试原则

- 历史验证包括 Approval 和 Submission 的 Maven 测试、临时 Docker MySQL 8.4 下的真实 OAuth2、REST、两种决定、跨店拒绝、重复决定和通知。持久化测试验证每次成功各生成一条审批记录，失败不新增，清理后快照匹配。后续 resume 占位通过 MockMvc 验证 401、403、501。本文没有重新运行测试。
- **测试前后状态必须一致**。记录原有服务和相关表的基线，优先使用独立临时 MySQL、随机密钥和临时端口，显式覆盖三个服务的数据源，确认没有连接开发库再写入。H2 仅适合部分测试，不能代替 MySQL 并发验证。
- 使用本轮唯一标记和 UUID。异常也要执行清理，按依赖顺序清理任务、审批记录、通知和申请，停止本轮启动的进程并移除本轮临时容器。对比员工历史、通知、两门店待审列表及相关表，记录未恢复项。不要删除用户原有数据或重置已有库。OAuth 授权记录不会因 logout 自动消失，完整无残留测试应隔离 Auth 库。
- 仓库 [Postman 目录](../postman/) 中的 inventory-approval-pending 是业务只读集合，inventory-approval-lifecycle 创建并撤回，inventory-approval-decisions 批准与拒绝。**旧 decisions 集合早于 Approval 落库，不能清理 approval_records**。双表上线后还须处理 outbox_tasks。未更新前不要在要求无残留的共享库上运行该写入集合。未要求时不生成新的 Postman 文件。

### 接续方式

用户希望按阶段逐步实现，并说明每步改动、测试及前后状态。讨论故障案例时一次讲一个。案例 7 已选择方案 A，允许员工在审批提交前竞争撤回。案例 11 已选择方案 B，原 Manager 离职时通过 Submission 的 approval_version 作废旧操作，确认结果后再释放占用。详见 [Outbox 设计](OUTBOX_DESIGN.md)。每完成一阶段，更新本文件、对应服务记录和设计文档中的实施进度。
