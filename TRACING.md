# 分布式追踪阶段总结与问题记录

**2026-12-16 · Docker Desktop Kubernetes · OpenTelemetry Java Agent、Jaeger 与 Grafana**

五个微服务已接入自动追踪。已验证库存查询的 HTTP 调用链，以及审批成功后经 Kafka 到 Aggregation 入库的链路。Grafana 可以按服务搜索，也可以按 Trace ID 查询。当前阶段到此结束，不接入 Loki，不补做定时重试的上下文传递。

## 1. 从哪里查看

打开 [Grafana Explore](http://localhost:3000/explore)，选择 **Jaeger → Search**，在 Service 中选择 `submission-service`，时间范围选最近一小时，点击 **Run query**。打开一条库存查询结果，展开时间线即可查看 Auth、Inventory 和 SQL 操作。已知 Trace ID 时可直接用 ID 查询。也可以打开 [Jaeger UI](http://localhost:16686)。

如果本机端口未转发，在两个 PowerShell 窗口分别运行以下命令并保持窗口打开。Pod 更换后，原有转发可能需要重启。

~~~powershell
kubectl --context docker-desktop -n monitoring port-forward --address 127.0.0.1 service/monitoring-grafana 3000:80
kubectl --context docker-desktop -n monitoring port-forward --address 127.0.0.1 service/jaeger 16686:16686
~~~

**看不到旧记录时**，先检查查询时间范围，再检查 Jaeger 是否重启。当前使用内存存储，最多保留 10,000 条 Trace。重启会清空记录。可使用有权限的员工账号经网关调用一次 `GET /api/stores/1/products/1/inventory`，等待几秒后重新搜索，无需创建审批数据。

## 2. 各组件负责什么

| 排查问题 | 使用的工具 | 示例 |
|---|---|---|
| 哪个接口变慢了 | Actuator、Micrometer 和 Prometheus | 从 Grafana 面板发现库存查询 P95 上升 |
| 一次请求的时间花在哪里 | OpenTelemetry Java Agent 和 Jaeger | 展开一次查询，比较令牌交换、库存服务和 SQL 的耗时 |
| 失败时应用具体记录了什么 | 当前用 kubectl logs 查看容器日志 | 查看 Kafka 发送异常和错误堆栈 |

Grafana 有两个独立数据源。Prometheus 仍是默认数据源，Jaeger 用于查询 Trace。两者配置在同一份 [监控栈 Helm 配置](k8s/monitoring/prometheus-values.yaml) 中。当前可以按服务和时间范围查找调用链，尚未配置通过 Exemplar 从指标面板直接跳转到具体 Trace。P95 是一段时间内的统计量，不能唯一确定一条请求。

### 集中式日志暂缓

Loki 用于集中存储和查询日志。通常由采集器将不同 Pod 的日志发送给 Loki，Grafana 通过 LogQL 按服务、时间和日志内容搜索。如果应用日志记录了 Trace ID，还可以用它检索同一次调用在多个服务中的日志。

本阶段只需要指标和调用链，保留现有容器日志查询方式。未部署 Loki 或日志采集器，也未配置 Grafana 日志数据源或 Trace 到日志的跳转。例如查看最近十分钟的审批日志可执行以下命令。

~~~powershell
kubectl --context docker-desktop -n inventory logs deployment/approval-service -c approval --since=10m
~~~

### TODO：资源允许时再评估 Elasticsearch 集中式日志方案

目前沿用 `kubectl logs`。本地 Docker Desktop 上次检查时可用内存约 1.9 GiB，已使用部分交换空间。暂不部署 Elasticsearch、Kibana、Filebeat、Logstash 或 Loki，也不为此调整现有微服务的 JVM。以下为备选方案，未实施。

~~~text
五个 Spring Boot 服务 → 标准输出 JSON → Filebeat → Elasticsearch（PVC）→ Kibana Discover
~~~

- [ ] 重新检查 Docker Desktop 和宿主机内存、交换空间及磁盘余量。先评估单节点 Elasticsearch，再逐个加入 Kibana 和 Filebeat。初始测试预算为容器上限 1 GiB、768 MiB、128 MiB，Elasticsearch 堆 512 MiB。合计 1,920 MiB 是计划上限，实际占用和稳定性待验证。
- [ ] 在 monitoring 命名空间配置 Elasticsearch 的认证、TLS、持久卷和索引生命周期。测试日志索引可从一个主分片、零副本、保留 1～3 天开始。单节点没有冗余。
- [ ] 通过 common-monitor 统一 JSON 日志字段，包括 `@timestamp`、`service.name`、`log.level`、`message`，在有追踪上下文时记录 `trace.id`。避免输出令牌、密码和敏感业务数据。
- [ ] 使用 Filebeat DaemonSet 采集业务容器日志，解析 JSON 后直送 Elasticsearch。仅在需要复杂格式转换或多目标分发时再评估 Logstash。
- [ ] 用一条真实请求验证 Jaeger 与 Kibana 的关联。在 Discover 中按 `trace.id` 搜索，核对服务、时间及日志内容，再验证 Pod 重启后数据保留和到期清理。

## 3. 自动埋点和部署方式

Trace 表示一次调用链，Span 表示其中的一次操作。多个 Span 共享 Trace ID，各自有独立的 Span ID，父子关系体现调用顺序。父操作的耗时可能包含子操作，排查时应看时间线，避免把各层耗时直接相加。

~~~text
inventory 命名空间
  Auth / Submission / Inventory / Approval / Aggregation
                │ Java Agent 通过 OTLP HTTP/protobuf 上报
                ▼
monitoring 命名空间
  Jaeger :4318/v1/traces → 内存存储 → Jaeger Query :16686 ← Grafana
  Prometheus ← 各服务 :9090/actuator/prometheus
~~~

- [Jaeger 配置](k8s/monitoring/jaeger-values.yaml) 使用 Helm Chart 4.21.0，镜像固定为 2.20.0。单副本同时负责接收和查询，Service 为 ClusterIP，不经业务网关。开发环境不需要 Elasticsearch。4317 已验证 HTTP/2 握手，实际数据走 4318。
- [Java Agent 补丁](k8s/monitoring/java-agent.patch.yaml) 使用 2.33.1。Init Container 把 JAR 复制到共享 emptyDir，业务容器只读挂载，JVM 通过 JAVA_TOOL_OPTIONS 加载。服务名取自 Pod 的 app 标签。Agent 的指标和日志导出均关闭，原来的 Micrometer 指标采集保持不变。
- [部署脚本](k8s/monitoring/enable-java-agent.ps1) 按服务修改 Deployment，默认只做服务端预演。注入 Agent 无需改业务代码或重打应用镜像。后续 Outbox 逻辑有 Java 代码变更，因此单独重新打包并滚动更新了 Approval 和 Aggregation。

以下命令供重建环境时使用。在仓库根目录执行，先预演，确认后加 `-Apply`。重新创建原始 Deployment 后需重新检查注入状态。

~~~powershell
.\k8s\monitoring\enable-java-agent.ps1 -Service auth,inventory,submission,aggregation,approval
.\k8s\monitoring\enable-java-agent.ps1 -Service auth,inventory,submission,aggregation,approval -Apply
~~~

## 4. HTTP 调用链验证

HTTP 请求通过 `traceparent` 传递上下文。服务端接收后创建子 Span，客户端发起下一次调用时继续传递。开发环境实际库存查询返回 HTTP 200，共有 3 个服务、19 个 Span。下图省略了部分客户端和数据库操作。

~~~text
Submission  GET /api/stores/{storeId}/products/{productId}/inventory
├── Auth  获取公钥、交换令牌和授权数据读写
└── Inventory  查询库存
    ├── Auth  获取公钥
    └── Repository → SQL SELECT → Transaction.commit
~~~

公钥等数据可能命中缓存，每次调用的 Span 数量不一定相同。19 个 Span 是这次观测结果。

## 5. Kafka 为什么需要考虑 Outbox

Kafka Producer 可以把追踪上下文放入消息 Header，Consumer 提取后继续追踪。原来审批事务只写 Outbox，独立定时任务每隔 5 秒读取待发送事件。定时线程从数据库取出业务数据时，原 HTTP 请求的上下文可能已经丢失。因此即使 Kafka 两端可以关联，也可能无法追溯到审批请求。

### 改动后的发送顺序

1. Approval 在同一个事务中保存审批结果和 Kafka Outbox 记录，并发布带 eventId 的本地 ApprovalCompleted 事件。事务回滚时不会触发提交后发送。
2. AFTER_COMMIT 监听器将该事件提交给独立的有界线程池。审批接口无需等待 Kafka ACK。正常路径下 Java Agent 能够跨这次线程切换传递上下文。
3. 即时发送与定时扫描都先通过数据库条件更新抢占事件。持有有效租约的发送方调用 Publisher，确认成功后标记 SENT。线程池拒绝任务或进程中断时，定时扫描仍可处理待发送或租约已过期的记录。
4. Aggregation 消费消息并将审批明细写入 approved_adjustments。夜间批处理和后续发往 Inventory 的业务不在此次验证范围。

公共实现见 [OutboxScheduler](common/common-kafka/src/main/java/com/libo/inventory/common/kafka/outbox/OutboxScheduler.java)、[OutboxDispatcher](common/common-kafka/src/main/java/com/libo/inventory/common/kafka/outbox/OutboxDispatcher.java) 和 [JdbcKafkaOutbox](common/common-kafka/src/main/java/com/libo/inventory/common/kafka/outbox/JdbcKafkaOutbox.java)。两个服务复用调度和发送逻辑。Approval 通过业务事件启用即时发送，Aggregation 保留原有批处理模式和开关。提取后两端共 24 个相关测试通过。

**可靠性边界**　租约减少并发重复发送，但如果 Kafka 已确认、数据库更新失败，后续仍可能重发。eventId 用于业务去重，Trace ID 用于观测。定时重试仍然有效，未在 Outbox 持久化追踪上下文，重试可能产生新的 Trace。

### 实测结果

~~~text
Approval  POST /api/approvals/{requestId}/approve
├── Submission  更新审批状态
├── INSERT / UPDATE approval.kafka_outbox_events
├── inventory.adjustment.approved publish
│   └── inventory.adjustment.approved process
│       └── INSERT aggregation.approved_adjustments
└── UPDATE approval.kafka_outbox_events
~~~

测试提交返回 201，审批返回 200 和 COMPLETED。Outbox 状态为 SENT，重试 0 次。两端数据库的 eventId 均为 `423002c2-6f89-49c3-a6b2-37377df073d1`。消费 Span 的父 Span 是发送 Span。审批、发布、消费与入库共享一条 Trace。验证时该笔数量为 1 的记录仍待批处理，batch_id 为空。

## 6. Grafana 搜索故障和版本选择

| 现象 | 原因和处理 |
|---|---|
| Jaeger 自带 UI 正常，Grafana 按 ID 可查，但健康检查和服务搜索返回 404 | Jaeger 2.23.0 的 /api/v3/services 返回 200，Grafana 依赖的旧 /api/services 返回 404。核对后将 Jaeger 镜像固定在 2.20.0，保留原 Helm Chart。 |
| 切换后旧 Kafka Trace 查不到 | 内存存储随进程重启清空。数据库中的审批和消费记录保留。未为恢复展示重复审批。 |
| 重新部署后本机页面打不开 | 检查 Pod 是否就绪，重新建立指向 Service 的本地端口转发。 |

切换后 Grafana 数据源检查返回 OK，服务列表包含五个微服务。重新执行只读库存查询，Grafana Explore 按 submission-service 搜索返回 HTTP 200，结果包含 [19 个 Span 的新 Trace](http://localhost:16686/trace/f2fabb2e0ead437689077facb432b909)。该链接仅在本地转发有效且记录仍在内存中时可用。下次升级 Jaeger 时需分别验证按 ID 查询和按服务搜索。
