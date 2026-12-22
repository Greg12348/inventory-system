# Inventory Kafka 讨论与交接记录

完整问答、取舍和测试边界见 [Kafka 故障讨论记录（第 1～8 个问题）](KAFKA_CORNER_CASES.md)。

## 目标

Approval 已实现 Producer 和批准成功事件入队。直接审批与对账确认共用 `ApprovalRecordRepository.finish()`，在同一个 Approval 本地事务中完成审批记录、REST 任务和 Kafka 事件写入。拒绝不入队。Aggregation 消费者、Kafka OAuth2 认证和 ACL 已接入。详见 [启动说明](KAFKA_SETUP.md)。

部署前核对 [迁移顺序](adjustment-approval-service/OUTBOX_IMPLEMENTATION.md)。即使调度关闭，批准仍会写入 v4 表。设置 `APPROVAL_KAFKA_OUTBOX_ENABLED=true` 后扫描并发送积压事件。第 6 步已通过 Approval 模块 23 项测试。第 7 步已在临时 MySQL 和 Kafka 验证，日常开发库已迁移。

## 已完成的 Docker 配置

根目录 compose.yaml 有单节点 Kafka 服务：

- 官方镜像 apache/kafka:4.4.0
- 单节点 KRaft，节点 ID 1，同时运行 Broker 和 Controller，不需要 ZooKeeper。
- Windows 本机入口 127.0.0.1:9092，内部双向 TLS 管理入口 kafka:29092。
- 集群 ID 固定为 QUGqZJlpQmy0RLbP7pTYnQ。
- 消息和集群元数据保存在命名卷 kafka_data。
- 业务客户端使用 SASL_SSL、OAUTHBEARER 和独立 ACL。启动 Kafka 前先启动 Auth dev。
- 自动创建 Topic 已关闭。
- Compose 内有一次性 kafka-init 服务，在 Kafka 健康后幂等创建业务 Topic。

已实际启动 Kafka，并验证 KRaft LeaderId 为 1、容器健康以及 Kafka ApiVersions 请求成功。Kafka 容器还有两个来自官方镜像的匿名卷，挂载到 /mnt/shared/config 和 /etc/kafka/secrets，当前未使用。

## 已创建的 Topic

inventory.adjustment.approved

用途是表示一项库存调整申请已批准。当前规划 Approval 发布、Aggregation 消费。拒绝事件不发到此 Topic。

| 配置 | 值 |
| --- | --- |
| 分区数 | 3 |
| 副本数 | 1，单节点 Demo 限制 |
| min.insync.replicas | 1 |
| 保留时间 | 7 天，604800000 毫秒 |
| 清理策略 | delete |

Kafka 实际查询已确认 Topic 创建成功，Topic ID 为 CAou3BMLSxKJxiFINCXpSg，三个分区的 Leader 都是节点 1。

Topic 参数在 kafka/init.sh。它只在 Topic 不存在时创建。修改 Compose 参数不会更改已存在 Topic。

```powershell
docker compose ps kafka
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties --list
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties --describe --topic inventory.adjustment.approved
docker compose exec -T kafka /opt/kafka/bin/kafka-metadata-quorum.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties describe --status
```

启动 Kafka 和初始化 Topic：
```powershell
docker compose up -d --no-deps --wait kafka
docker compose run --rm --no-deps kafka-init
```

停止 Kafka：
```powershell
docker compose stop kafka
```

不要用 docker compose down -v 停止 Kafka，该命令会删除项目内的 MySQL 数据卷。详见 KAFKA_SETUP.md。

## 术语讨论结论

- Topic 是按业务事件分类的消息流，类比数据库表有助于初步理解。
- Producer 与 Topic 是多对多关系。一个 Producer 可发布多个 Topic，多种 Producer 也可发布同一 Topic。
- Consumer 订阅 Topic。不同 Consumer Group 可各自读取完整事件流。
- 业务上先由 Approval 发布、Aggregation 消费。ACL 已限制发布者。
- approved 表示已经发生的批准事件。拒绝事件可另行评估 inventory.adjustment.rejected。

## 最初讨论计划（历史记录）

用户要求逐步配置。下一步讨论已有 Topic 的 3 个分区是否适合当前 Demo。不要重复创建。

1. 讨论单节点下副本数 1 的限制。
2. 讨论消息保留期和清理策略。
3. 讨论消息 Key 与同商品、同门店的顺序需求。
4. 讨论 Kafka OAuth2 服务认证与 ACL。现有 Kafka 使用 PLAINTEXT，尚未配置 OAuth2。
5. 确定事件 Schema、eventId、operationId 和版本字段。
6. 决定 Approval 数据库更新与 Kafka 消息发送的一致性。审批后直接 send 会留下 DB 与 Kafka 不一致的窗口。先讨论持久化待发送事件的方式，再实现 producer。
7. 用户逐步指示后实现 Approval Producer，然后设计 Aggregation Consumer、offset、消费幂等及失败处理。

## 第 7 步联调记录（2026-12-14）

ApprovalDeliveryIT 使用真实 Approval 服务层、Spring 事务、MySQL 8.4、Kafka 4.4.0 和临时 Java Consumer。Auth 与 Submission 使用模拟响应，未覆盖 HTTP 鉴权或 Aggregation。测试容器已清理。

复测使用专用空库和空 Topic，固定端口仅供隔离测试。从项目根目录分阶段运行 `mvn -f adjustment-approval-service/pom.xml "-Dtest=ApprovalDeliveryIT" "-Dit.phase=offline" test`，后两次分别将 phase 改为 online、duplicate。每次运行使用独立 JVM，三个阶段共享同一个临时库。

1. offline 阶段使用本机 23379 端口的空 approval 库，用户 integration，密码由 IT_DB_PASSWORD 提供。保持 29379 端口无 Broker。测试自行建表，验证重复批准、拒绝、断线重试、遗留租约和插入失败回滚。
2. online 前启动临时 Kafka，客户端地址和 advertised listener 使用 127.0.0.1:29379，创建同名空 Topic，3 分区、1 副本。调度器恢复两条任务并发送新批准，共 3 条 SENT。实测 Key 为 1:101，分区 0，offset 0、1、2，消息字段与审批快照匹配。
3. duplicate 阶段故意省略首次 ACK 后的状态写回，租约到期再次投递。offset 3、4 的消息具有相同 eventId、Key 和完整 JSON。后续 Aggregation 应在业务事务内按 eventId 去重。

## OAuth2 联调（2026-12-14）

隔离 MySQL、Kafka、Auth、Submission、Approval、Aggregation 使用真实服务完成单次正常审批。
生产者与消费者分别取得服务 JWT，Outbox 为 SENT，明细入库且 batch_id 为空，消费组 lag 为 0。
隔离 Auth 使用 40 秒令牌，已观察到两个身份均自动申请第二枚令牌。日常环境为 900 秒。
本机保留原 Kafka 数据卷和 Topic ID，两种身份已验证可读取 Topic 元数据。
夜间汇总及 Inventory 尚未接入这条链路。

### Case 6：单条异常消息阻塞消费

重试计数保存在消费线程内，Consumer 重启或分区重新分配后可能重新计数。三次上限仅适用于同一线程连续处理该记录的场景。

Aggregation 使用 DefaultErrorHandler 和 DeadLetterPublishingRecoverer。消息解析、校验、Key 不匹配和内容冲突直接投递到 inventory.adjustment.approved.dlt。其他监听器异常按 1、2、4 秒退避，首次加三次重试仍失败后投递死信。完全相同的重放继续幂等忽略。

DLT 写入使用专用 OAuth 身份，保留原 Key、消息体及源位置等头信息。收到 DLT ACK 后才允许原分区消费进度越过失败记录。DLT 写入与 Offset 提交之间仍可能重复投递。数据库整体故障也会触发有限重试和死信，应监控积压与 DLT 增量。自动回放和人工审查尚未实现。

## 消费性能讨论摘要（2026-12-15）

相关讨论已整合到 [第 5 节](KAFKA_CORNER_CASES.md#case-5)。

### Case 5：消费速度跟不上生产速度

决定保留单条消费。当前 Topic 有 3 个分区，Aggregation 每实例默认 3 个并发 Consumer，单条事务，AckMode.RECORD。高峰期手动调整并发，同组有效并行度受分区数限制。暂不动态扩分区。夜间按门店和商品汇总仍是独立的后续计划。

已在本地验证同组 3 个 Consumer 各分配 1 个分区。通过 AGGREGATION_KAFKA_CONCURRENCY 手动调整并重启服务。当前 3 个分区均已分配时，继续添加同组 Consumer 无法增加分区并行度。

已实现短事务。Listener 在事务外解析 JSON 和校验 Kafka Key，Repository 在单条事务内直接 INSERT。仅唯一键冲突时查询并比较已有数据，完全一致的重投保留原批次，内容冲突则报错。数据库事务提交后 Listener 返回，由容器提交 Offset。

现阶段不调整连接池、主键或索引，暂缓归档和分库分表。尚未压测，后续按连接等待、写入延迟和锁竞争等实测指标决定是否优化。

| 方案 | 优点 | 代价 |
| --- | --- | --- |
| 单条消费 | 单条回滚，便于定位失败、核对重复事件和内容冲突 | 每条消息单独提交事务，吞吐量可能受数据库限制。重试期间或死信写入失败时仍需关注积压 |
| 批量消费配合 JDBC Batch | 减少数据库往返和事务提交次数，可能提高吞吐量 | 整批事务中一条出错可能导致整批回滚、重放。需处理批内和跨批重复、冲突与失败隔离。大事务可能增加锁竞争、内存和延迟，处理过久可能超过 max.poll.interval.ms 并触发再均衡 |

尚无压测证据表明数据库写入是瓶颈。后续计划通过 Prometheus、Grafana 和告警观察积压。若 Lag 持续增长且压测确认瓶颈在数据库提交，再对比单条与每批最多 50～100 条的吞吐、延迟、回滚和幂等表现。max.poll.records 只是单次拉取返回记录数的上限，不要求等到满批。
