# 库存调整申请继续使用 MySQL

## 最终决定

Submission 和 Approval 继续各自使用 MySQL。停止为同一份申请引入 MySQL 与 MongoDB 双库读写。开发停在 Stage 3.9。已有改动在不影响原有系统的前提下保留，本次不回撤、不部署、不执行迁移脚本。

## 为什么停止迁移

最初希望让不同申请类型拥有独立字段和版本。例如商品损坏需要损坏程度，商品过期需要批次号和到期日。原方案让 MySQL 保存公共字段和流程状态，MongoDB 保存模板与专属详情，使用 requestId 关联。Approval 仍用 MySQL 保存审批快照。

这会引入一个时间窗口。员工提交后，MySQL 可能已经提交，而 MongoDB 尚未写入详情。此时经理打开申请可能看不到完整内容。为此需要额外的同步任务、重试、状态控制和故障恢复。当前需求主要是字段可变，暂时不值得承担这些成本。

## 已保留的工作

| 阶段 | 已完成的设计或代码 | 实际边界 |
|---|---|---|
| Stage 1 | MySQL 的 details_status、mongo_outbox_tasks 和审批快照扩展脚本，MongoDB 集合与示例模板脚本 | 脚本存在不代表数据库已执行迁移 |
| Stage 2 | MongoDB 文档模型、Repository 和独立的 mongo Profile | 默认关闭，正常运行无需启用 |
| Stage 3.1–3.5 | 字段类型、模板查询服务、员工模板查询 API、公共与专属模板合并及重名检查 | 模板查询接口仅在 mongo Profile 下启用 |
| Stage 3.6–3.9 | Java 校验器支持必填、七种类型、枚举选项、整数、最小值、最大长度、数组元素及未知字段检查 | 尚未接入申请提交 API |

## 运行与维护边界

- 保持 [Submission 默认配置](adjustment-submission-service/src/main/resources/application.properties)，不启用 mongo Profile，不为本方案新增数据库部署。
- 停止 Stage 3.10 及后续迁移工作。未实现的双库写入、同步重试、详情合并读取和审批快照接入不作为现有功能。此前讨论的前端动态渲染也仅为设计。
- 保留条件是原有提交、查询和审批流程不受影响。关闭 Profile 只控制相关组件的加载。本次仅更新文档，未对原有业务流程做回归验证。
- 此决定仅涉及 MongoDB 迁移。原有 Approval 向 Kafka 发布事件的 Outbox 继续保留。

## 如果未来需要动态表单

优先评估 MySQL 模板表与 JSON 专属详情。固定字段和审批状态继续使用关系型列，模板按类型和版本保存，申请记录引用提交时的模板版本。公共数据和专属详情可以在同一个 MySQL 本地事务内写入。复用 Java 校验逻辑前，需要解除校验器与 MongoDB 文档模型的耦合。该替代方案尚未实施。

原始讨论见[历史迁移方案](todo/MONGODB_MIGRATION.md)。
