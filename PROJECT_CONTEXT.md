# 项目交接记录

MongoDB 改造每一步单独生成一份 PDF，标注对应的 Stage 编号。只记录当步的内容与验证结果，不包含后续计划或路线图。

后续新增的 TODO 文档统一放在根目录 `todo/`，每个主题单独建文档，并更新 [TODO 索引](todo/README.md)。

独立告警页面、四条规则、Inventory 宕机与恢复实测见 [Alertmanager 告警记录](ALERTMANAGER.md)。消费组积压规则仍待 Kafka Exporter 提供指标。

Java Agent、HTTP 和 Kafka 调用链、Outbox 改造及 Grafana 搜索兼容问题见 [分布式追踪阶段总结](TRACING.md)。集中式日志暂缓，文档第 2 节保留了 Elasticsearch 方案和 TODO。

Grafana 的 16 个面板、HTTP 百分位、库存与审批批量测试、Kafka 重复统计修复及待汇总测试数据见 [Grafana 阶段总结与问题记录](GRAFANA.md)。

Prometheus 部署、PodMonitor 自动发现、监控端口隔离、PromQL 验证与 Grafana 交接见 [Prometheus 阶段总结与问题记录](PROMETHEUS.md)。

五个服务的监控端点、审批计数、K8s 探针、部署验证及待办见 [Actuator 与 Micrometer 阶段总结](ACTUATOR.md)。

Docker Desktop Kubernetes、Envoy Gateway、Kafka 跨环境通信及联调结果见 [Kubernetes 与 API Gateway 部署及问题记录](KUBERNETES_API_GATEWAY.md)。第 9 节记录 Redis 全局限流及验证范围，第 10～12 节汇总 Gateway、负载均衡、HPA、NetworkPolicy 和环境隔离 TODO。

库存查询的熔断、重试和降级决策见 [Circuit Breaker 讨论记录](CIRCUIT_BREAKER.md)。

库存查询的员工限流、API 限流和重试预算见 [Rate Limiter 讨论记录](RATE_LIMITER.md)。

库存调整从审批到夜间汇总的职责边界、失败恢复和人工处理决定见 [Saga Pattern 讨论记录](SAGA_PATTERN.md)。

## 2026-12-12 当前交接入口

下次继续审批功能时，先读 [Approval 开发记录](adjustment-approval-service/PROJECT_CONTEXT.md)，再读 [REST 与双表 Outbox 设计](adjustment-approval-service/OUTBOX_DESIGN.md)。联动改动见 [Auth](auth-service/PROJECT_CONTEXT.md) 和 [Submission](adjustment-submission-service/PROJECT_CONTEXT.md)。继续前核对 Git 工作区、分支与实际代码，保留用户已有修改。

- Approval、Submission、Auth 已写入双表 Outbox、操作幂等、只读对账和作废代码。详见 [实施记录](adjustment-approval-service/OUTBOX_IMPLEMENTATION.md)。尚未编译、测试和执行迁移。按用户指示等待验证安排。手动恢复默认关闭。
- 测试前后业务状态必须一致。优先使用临时 Docker MySQL，清理本轮数据并复核。旧审批 Postman 集合不会清理独立 Approval 库，不能直接用于需要无残留的共享库测试。

以下保留早期交接记录，日期较新的服务文档优先。

## 项目结构

项目根目录：`D:\Study Data\ICC\inventory`。

五个独立的 Spring Boot 服务均使用 Maven、Java 21、Spring Boot 4.1.2：

| 服务 | 包名 | 端口 |
| --- | --- | --- |
| adjustment-submission-service | com.libo.inventory.submission | 8081 |
| adjustment-approval-service | com.libo.inventory.approval | 8082 |
| adjustment-aggregation-service | com.libo.inventory.aggregation | 8083 |
| inventory-service | com.libo.inventory | 8084 |
| auth-service | com.libo.inventory.auth | 8085 |

在各服务目录运行 `mvn spring-boot:run`，使用 `mvn clean verify` 构建。
创建服务时四个构建均通过；加入 MySQL 配置后，inventory-service 的 `mvn -B -q -f inventory-service/pom.xml verify` 也已通过。此次更新文档未重新构建。
本机 JDK 路径为 `D:\Daily Tool\Java21`，IDEA 的 Project SDK 和语言级别应使用 Java 21。
根目录 `.gitignore` 已配置 Maven 输出、IDE 配置、环境文件等忽略规则。

## 已完成的 Git 操作

- 初始化了包含四个服务的单一 Git 仓库。
- 关联 GitHub： https://github.com/Greg12348/inventory-system
- 使用 `feature/submission-service` 分支进行 Git 练习，在 submission 服务中添加过 `GET /hello`，返回 `Hello World!`。
- PR #1 已合并到 main。
- 创建 `feature/submission-cleanup` 分支，删除了 Hello World 接口。
- 清理分支和早期交接文档已通过 PR 合并到 main（PR #2、#3）。
- 已创建 `feature/inventory-service`，提交 MySQL 配置，提交为 `c59ccb1 SQL`。

已核实的提交记录（从早到晚）：

```text
5865685 chore: initialize microservices project structure
ee06561 git test
fa11b9d Merge pull request #1 from Greg12348/feature/submission-service
0a11aeb refactor: remove hello world endpoint from submission service
2e0b626 Merge pull request #2 from Greg12348/feature/submission-cleanup
cabb462 docs: save project progress and git context
e7cb445 Merge pull request #3 from Greg12348/feature/submission-cleanup
c59ccb1 SQL
```

## 服务开发记录

- 2026-11-13：auth已改为Spring标准OAuth2/OIDC Authorization Server，测试用户保持，员工授权码+PKCE。自定义JSON登录已移除；新版Postman为inventory-oauth2-pkce-security，73请求，保留业务数据清理与前后基线检查。生产持久化/密钥管理尚未接入。

- 2026-11-13：新增 [auth-service](auth-service/README.md)，端口8085。dev/test下固定测试账号登录、密码比对、JWT签发和JWKS公钥发布已完成；无员工数据库、服务间认证或完整OAuth2流程，尚未接入业务服务。进度见 [auth-service/PROJECT_CONTEXT.md](auth-service/PROJECT_CONTEXT.md)。

服务间调用计划使用 Kubernetes Service Discovery 定位服务。调用方身份验证仍待配置。

submission 的库存查询功能及后续开发上下文见 [adjustment-submission-service/PROJECT_CONTEXT.md](adjustment-submission-service/PROJECT_CONTEXT.md)。

inventory-service 的 Codex 开发进度、配置变更、测试和历史记录已迁移至 [inventory-service/PROJECT_CONTEXT.md](inventory-service/PROJECT_CONTEXT.md)。

继续开发前先阅读对应服务记录，并检查 git status、git branch -vv、git log -5 --oneline。历史提交列表仅为早期快照，当前状态以 Git 为准。

后续 inventory-service 的记录更新到该服务目录下；共享的 MySQL 启动说明仍在根目录 [MYSQL_SETUP.md](MYSQL_SETUP.md)。未经用户要求，不自动提交、推送或合并。
