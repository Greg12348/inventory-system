# Approval 到 Aggregation 的 Kafka 故障讨论记录

2026-12-15 整理。本文按消息移动顺序复盘第 1～8 个问题。问答按讨论原意整理，示例中的时间和数量用于说明机制。实际测试结果单独标明。部署步骤见 [Kafka 启动说明](KAFKA_SETUP.md)，早期联调记录见 [交接文档](KAFKA_HANDOFF.md)。

## 我们要保证什么

一次批准成功后，Approval 应留下可恢复的发送记录。Aggregation 收到同一笔审批多次，也只应保存一条有效明细。本文的验证终点是 `approved_adjustments`，夜间汇总和 Inventory 扣增库存属于后续工作。

| 问题 | 当时最关心的事 | 最终决定 |
| --- | --- | --- |
| [1. 发送失败](#case-1) | 进程重启后谁记得还有消息没发 | Outbox 持久化重试，耗尽转 FAILED，人工审查仅留 TODO |
| [2. 发送结果不确定](#case-2) | 重发相同消息为什么还会重复 | 复用原事件，消费端按唯一键和内容去重 |
| [3. Broker 宕机](#case-3) | 收到 ACK 后消息还可能丢吗 | 接受开发环境单副本风险，记录生产建议 |
| [4. 积压与过期](#case-4) | 在数据过期前如何发现 | 可以直接查看消费组，监控与告警暂缓 |
| [5. 消费能力不足](#case-5) | 并发、批量和数据库先改哪个 | 默认并发 3，手动调节，保留单条短事务 |
| [6. 异常消息阻塞](#case-6) | 哪些直接进 DLQ，哪些先重试 | 已实现分类处理，隔离环境验证了主要路径 |
| [7. Rebalance](#case-7) | 为什么重试日志出现两次第 1 次 | 接受偶发计数重置，不增加持久化计数 |
| [8. 数据已提交但 Offset 未提交](#case-8) | 重启后会多算一次吗 | 已有消费幂等，新增 MySQL 回归测试通过 |

### 用一笔审批贯穿整条链路

沿用 [测试消息](adjustment-aggregation-service/src/test/resources/kafka/adjustment-approved-v1.json) 的例子。门店 1、商品 101、破损数量 5，Kafka Key 为 `1:101`。下文用 E1 简称这笔批准事件的 UUID。数量代表审批明细中的数量，未在这里执行库存增减。

1. Approval 确认批准，通过 `ApprovalRecordRepository.finish()` 完成本地事务，写入完整事件快照。拒绝不会生成批准事件。
2. `KafkaOutboxScheduler` 领取记录，调用 `AdjustmentApprovedPublisher` 发送到 `inventory.adjustment.approved`。
3. Broker 确认写入后，Approval 才把 Outbox 标记为 `SENT`。这时还不能推断 Aggregation 已入库。
4. Aggregation 监听器解析消息、校验 Key，Repository 在事务中写入明细。监听器成功返回后，容器按记录提交消费进度。处理失败时走第 6 节的分支。

| 标识 | 回答的问题 | 重试或重放时的意义 |
| --- | --- | --- |
| requestId | 哪一笔库存调整申请 | 防止同一申请被当作两笔调整 |
| operationId | 哪一次审批操作 | Approval 避免为同一操作重复建事件，Aggregation 也检查唯一性 |
| eventId | 哪一个批准事件 | 同一事件再次发送时保持不变 |
| storeId:productId | 哪家门店的哪个商品 | 用于分区及核对消息，不能用于去重，同商品可以有多笔合法申请 |
| Topic、Partition、Offset | Kafka 日志中的哪条记录 | 同一业务事件可能有多个位置，同一位置也可能被读取多次 |

<a id="case-1"></a>
## 1. Producer 发送失败，审批已经通过怎么办

**最初的问题是，审批通过且没有出错时，能否直接调用 Publisher？**

考虑两个动作之间的空隙。先提交审批数据库，再调用 Kafka，服务若正好在中间重启，审批已完成却没有发送记录。先发送再提交数据库，若数据库回滚，下游可能已经拿到一笔本地未完成的审批。即便通常两步都很快，也无法靠调用顺序消除这两个窗口。

**为什么叫 Outbox？对应哪张表？已经有一个了，为什么还要再建？**

Outbox 可以理解为发件箱。写好要发出的内容，先保存，投递程序稍后取走。Approval 中有两个外部动作，完成条件各自独立。

| Approval 表 | 目标 | 什么算完成 |
| --- | --- | --- |
| `outbox_tasks` | Submission 的 REST 审批操作 | 确认审批决定已生效，任务为 SUCCESS |
| `kafka_outbox_events` | Kafka 批准事件 | Kafka 已确认且本地成功写回 SENT |

正常审批和对账确认都走同一个收尾方法。它在同一个 Approval 本地事务中把审批标为 COMPLETED、REST 任务标为 SUCCESS，并仅在批准时插入 PENDING 事件。如果最后一步失败，本地收尾一起回滚。Submission 已经完成的决定要通过对账恢复。Kafka 发送失败时无须重新审批。

**为什么让 Outbox 负责重试，Publisher 不能自己重试吗？**

- Kafka Producer 可以在一次发送的超时范围内处理短暂故障。当前配置启用幂等发送和 `acks=all`，投递超时 30 秒。
- Publisher 取出已保存的 Topic、Key、payload，调用 `KafkaTemplate.send()`，返回异步结果。只在进程内循环重试，重启后就丢失了待办信息。
- 调度器读取数据库中到期的事件，等待发送结果，记录失败原因和下次尝试时间。即使应用关停一小时，重新启动后仍能找到到期记录。

**一次失败实际怎么走？**

假设调度已开启，E1 第一次发送时 Broker 不可达。以下时间以每次确认失败的时刻为起点，实际还要加扫描和发送等待时间。

| 时点 | 状态 | 结果 |
| --- | --- | --- |
| 批准事务提交 | PENDING | 原始 JSON、Key 和 eventId 已经保存 |
| 调度器领取 | SENDING | 加 60 秒租约，记录持有者，版本递增 |
| 第一次失败 | PENDING | 保存错误，5 秒后可重试 |
| 第二次失败 | PENDING | 10 秒后可重试，后续间隔为 20、40、80、160 秒，最高 300 秒 |
| 某次获 ACK 且写回成功 | SENT | 写入 published_at，停止自动发送 |
| 首次发送和 10 次重试均明确失败 | FAILED | 停止自动重试并记录错误，保留事件供排查 |

调度器默认关闭，通过 `APPROVAL_KAFKA_OUTBOX_ENABLED=true` 开启。每轮结束后等待 5 秒，每轮最多查 50 条，逐条领取。关闭调度仍会入队。如果在 SENDING 时进程退出，租约到期后可以重新领取。回写时校验持有者与版本，避免旧任务覆盖新结果。租约重领与已记录失败的重试计数是两回事。

**始终失败一定是 Kafka 宕机吗？跟 DLQ 有关吗？**

也可能是网络不通、认证失败、权限不足或 Topic 未初始化。先看 `last_error`、重试次数和应用日志。如果大量事件一起失败，优先检查共用依赖。若只有一条反复失败，再核对该事件。若全部停在 PENDING 且没有发送日志，先检查调度开关。

这里尚未确认消息进入源 Topic，依赖同一个不可达的 Kafka 来保存失败记录也可能失败。双方决定保留数据库里的 FAILED 记录。用户明确要求人工审查先只留 TODO，因此目前没有工单、通知、自动补发或人工审批页面。第 6 节的 DLQ 处理已经读到的消息。

<a id="case-2"></a>
## 2. Broker 已写入，但 Producer 没拿到确认

**和第一个问题有什么区别？从 Producer 看，不都是没收到确认然后重试吗？**

观察结果可能完全一样。差别在 Broker 端发生了什么，超时本身无法告诉发送方是哪一种。

| 真实情况 | 第一次以后 Kafka 有几条 E1 | 再发送一次且成功后的可能结果 |
| --- | --- | --- |
| 请求根本没到 Broker | 0 | 1 条 |
| Broker 已写入，ACK 在返回途中丢失 | 1 | 应用重新发起发送，可能有 2 条 |
| ACK 已到，写回 SENT 前进程退出或数据库失败 | 1 | 租约到期后重发，也可能有 2 条 |

**每次重试要生成新消息吗？发送完全一样的消息行不行？**

正是这样做的。直接复用数据库保存的 Key、eventId 和完整 JSON，不重新读取可变的业务数据，不重新生成时间或 UUID。Kafka 允许两条内容相同的记录共存。Producer 幂等能处理客户端协议层面的重复请求，应用再次调用 send 时不能指望 Kafka 根据 JSON 或 Key 自动合并。

**所以解决方案就是 eventId 吗？**

还需要接收方真正执行去重。E1 第一次写入明细，第二次命中唯一约束后比对版本和业务字段。内容一致就正常返回，内容冲突就报错。仅打印 eventId 或先查再无条件插入都不能保证并发安全。完整判断见第 8 节。

**联调证据**　Approval 的隔离联调刻意省略第一次 ACK 后的状态写回。租约到期后，同一分区 Offset 3 和 4 的 eventId、Key 和完整 JSON 相同。这验证了应用重发可能生成两条记录。测试模拟的是 ACK 后未写回，未在网络中拦截 ACK。

<a id="case-3"></a>
## 3. Broker 宕机，已确认的消息安全吗

**Broker 承担什么职能？和 Kafka 宕机一样吗？**

Broker 是 Kafka 集群中存储分区日志并服务读写请求的节点。比如 E1 被分配到 P0，Producer 向 P0 的 Leader 写入，记录取得分区内的 Offset。Consumer 随后按消费位置读取。Consumer 暂时离线时，Broker 仍按保留策略保存记录。

本地 Compose 只有节点 1，一台机器同时承担 Broker 和 Controller，三个分区都在它上面。它停止时本地 Kafka 读写都受影响。多个 Broker 的集群中，某个节点停止后，若存在可用的同步副本且集群能完成选主，受影响分区可以恢复。能否继续写入还取决于同步副本数。

**已经用了 acks=all，为什么还要副本？**

| 场景 | 结果 |
| --- | --- |
| 本地 3 分区、每分区 1 副本、最小同步副本数 1 | 每条记录只有一份。3 个分区提供并行度，不会复制同一条记录 3 次 |
| 进程退出，数据卷完好 | 服务暂停，重启后通常可以从原日志恢复 |
| 唯一副本的存储永久丢失 | 即使 Approval 已记为 SENT，也可能无法再读到 E1，普通 Outbox 扫描不会重发 SENT |
| 生产建议为每分区 3 副本、最小同步副本数 2，配合 acks=all | 等待当前同步副本确认。同步集合不足 2 时拒绝相应写入，避免只剩一份仍确认成功 |

**决定**　开发环境保留单节点和持久卷，生产建议尚未部署。不能把停止容器等同于丢失数据，也不能将单节点 ACK 理解为跨节点容灾。

<a id="case-4"></a>
## 4. 消息积压，Consumer 还没读到就过期

**当时为什么把积压和过期放在一起讨论？**

生产持续快于消费，或消费者长时间停止，都会让未处理记录增加。源 Topic 配置 `cleanup.policy=delete`，保留时间 7 天。Kafka 清理旧日志段时不会等所有消费组读取完毕。7 天是保留配置，实际清理以日志段和检查周期为单位。

例如周一写入 E1 后 Aggregation 停了 8 天。重启时如果 E1 所在日志段已删除，消费组即使记得旧 Offset 也读不回它。当前 `auto.offset.reset=earliest` 在没有有效提交位置时从仍可读取的最早位置开始，无法恢复已删除的历史。此时即使后来 Lag 降为 0，也不能据此证明过去的明细完整。

**一般怎么发现积压？Consumer Lag 在哪里看？**

本地可以在项目根目录执行以下只读命令。使用自定义消费组时，将默认组名替换为实际的 `AGGREGATION_KAFKA_GROUP_ID`。

```powershell
docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties --describe --group adjustment-aggregation-service
```

假设某次查看得到如下结果，数字仅为示例。

| PARTITION | CURRENT-OFFSET | LOG-END-OFFSET | LAG | 解读 |
| --- | ---: | ---: | ---: | --- |
| 0 | 120 | 150 | 30 | 组提交的下一个位置是 120，日志末端是 150 |
| 1 | 90 | 90 | 0 | 当前已追平 |
| 2 | 60 | 60 | 0 | 当前已追平 |

再过一分钟，若 P0 变成 140 / 200，消费者前进了 20，生产端增加了 50，Lag 从 30 增到 60。消费者在工作，仍然追不上。若 P0 一直停在 120，先看该分区有没有消费者、是否在反复处理同一条异常记录。若所有分区都停住，检查服务是否启动、消费是否开启以及数据库是否可用。

**只看 Lag 数字够吗？**

- Lag 表示位置差，不能直接换算成等待时长。高峰期短暂增加后迅速回落和连续数小时增长应分别处理。
- 一条很旧的消息也可能接近保留期限。需要同时关注最老未处理记录的年龄，不能只设总条数阈值。
- 查看分区明细能够发现单个热点。组没有活跃成员、从未提交 Offset 或监控数据缺失时，也不能直接当作 Lag 为零。
- Approval 端尚未发出的 PENDING 不会出现在 Kafka Lag 里。转入 DLT 的消息也可能已经不再占用源组 Lag。

**决定**　当前可以使用命令行检查。讨论中考虑的长期方案是 Prometheus 采集指标、Grafana 展示趋势、Alertmanager 通知。监控部署、最老消息年龄采集和告警阈值留待后续。发现积压后如何提升消费速度，单独放在下一节。

<a id="case-5"></a>
## 5. 消费跟不上生产，应该先改哪里

**第一轮选择是增加 Consumer。为什么不能一直加？**

同一消费组中，一个分区在同一时刻只由一个组成员负责。当前源 Topic 有 3 个分区，Aggregation 使用同一个组 `adjustment-aggregation-service`。下表仅展示可能的分配。

| 同组 Consumer 总数 | 分配示例 | 影响 |
| ---: | --- | --- |
| 1 | A 负责 P0、P1、P2 | 三个分区共用一个处理线程 |
| 2 | A 负责 P0、P1，B 负责 P2 | 可以并行处理两个分区的工作 |
| 3 | A、B、C 各负责一个分区 | 当前分区并行度已用满 |
| 6 | 例如两实例各 3 个 Consumer | 最多 3 个同时持有分区，其余等待 |

**能动态调整 Partition 吗？高峰期怎么处理？**

可以扩分区，但扩分区不会把旧积压自动搬到新分区。若只有 P0 很忙，增加空闲 Consumer 也无法把同一个 P0 同时交给多人。更换消费组名会产生另一套消费进度，也不能用来给原组分摊工作。

用户选择手动调节。已配置每实例默认并发 3，本地曾验证三个成员各持有一个分区。修改 `AGGREGATION_KAFKA_CONCURRENCY` 后重启实例生效。若低峰时降到 1，高峰可以调回 3。当前已经是 3 时，应先定位瓶颈。未实现自动扩分区或自动伸缩。

**第二轮讨论批量消费。Kafka 一次能拉多条，原来就有 Batch 吗？**

这里有几个容易混淆的动作。

| 动作 | 当前含义 |
| --- | --- |
| Approval 调度器一次查 50 条 | 限制本轮待发送记录数，仍逐条领取和发送 |
| Kafka Consumer 一次 poll 返回多条 | 客户端拉取行为。`max.poll.records` 限制一次返回的上限，不要求凑满 |
| Aggregation 批量监听和 JDBC Batch | 一次将多条记录交给业务代码并批量写库，目前没有启用 |
| 夜间业务汇总 | 对已入库的审批明细做业务计算，是独立的后续需求 |

用户最初准备实现 Consumer Batch，随后要求先讨论缺点。对比同一批 100 条消息中第 37 条出错的情况，取舍如下。

| 维度 | 当前单条监听、单条事务 | 假设改用整批事务配合 JDBC Batch |
| --- | --- | --- |
| 吞吐量 | 每条都要提交事务 | 减少数据库往返和提交次数，有机会提升吞吐 |
| 失败范围 | 前 36 条已提交，单独处理第 37 条 | 若整批回滚，前 36 条也要重做，需设计失败条目隔离 |
| 幂等 | 一次核对一条记录 | 需处理批内重复、跨批重放及部分冲突 |
| 延迟与资源 | 单条提交快，事务短 | 大批次可能延长锁持有时间、增加内存与尾延迟 |
| 消费稳定性 | 单条定位和重试较直观 | 一轮处理过长可能超过 max.poll.interval.ms，引起再均衡 |

**最终决定**　保留单条消费和 `AckMode.RECORD`。若压测确认数据库提交开销是主要瓶颈，再考虑用每批最多 50～100 条作为实验组，对比吞吐、延迟、回滚和幂等结果。这个数字没有配置到当前服务。

**第三轮讨论数据库。只优化最重要的一项，是什么？**

先减少正常路径的数据库操作和事务占用时间。检查后发现已有以下实现，因此这轮没有额外改表。

1. 在事务外解析 JSON、校验事件和 Kafka Key，避免无效消息占用数据库事务。
2. 在短事务里直接 INSERT，正常消息不需要先查一次。依靠唯一约束处理同时到达的重复记录。
3. 只在唯一键冲突时读取并比较已有数据。完全匹配则保留原记录及批次，冲突走异常处理。

尚未压测，无法断言数据库是瓶颈。若再出现积压，结合连接等待、写入耗时、锁等待和分区负载判断。暂不扩大连接池、不改主键或索引，也不做归档、分库分表。

<a id="case-6"></a>
## 6. 一条异常消息卡住整个分区，何时送 DLQ

**DLQ 适用于哪个环节？**

假设 P0 上连续三条记录为 40、41、42。40 已入库，41 的 JSON 损坏，42 完全正常。若消费者一直重试 41，42 就无法继续推进。DLQ 是保存失败消息的处理方式，本项目通过单独的 Kafka 死信 Topic（DLT）实现。它让问题记录有地方保留，后续正常记录可以继续消费。

**建议全部重试，还是直接进 DLQ？原来有代码吗？**

先前的处理器遇错会停止监听。讨论后决定按异常类别选择处理路径。判断标准是原样再读一次有没有可能恢复。当前 `ApprovalDeliveryConfig` 的具体规则如下。

| 异常 | 例子 | 动作 |
| --- | --- | --- |
| JacksonException | 消息不是合法 JSON，无法解析 | 直接送 DLT |
| IllegalArgumentException | 空消息、校验不通过、Key 与门店商品不符、时间精度超限 | 直接送 DLT |
| ConflictingApprovalException | 同一 eventId 的数量从 5 变为 6，或其他唯一键被不同事件占用 | 直接送 DLT |
| 其他进入错误处理器的异常 | 数据库短暂断连或写入失败 | 最多再试 3 次，仍失败则送 DLT |
| 已存事件的相同重放 | 同一事件、相同版本和业务数据 | 正常返回，不重试、不送 DLT |

分类依据是异常类型。并非每个数据库错误都能恢复，隔离测试里故意触发的 CHECK 约束也会走重试路径。数据库整体不可用时，正常消息同样可能陆续进入 DLT，这是现有策略的局限。

**重试 3 次是总共处理 3 次吗？**

同一线程连续处理同一条记录时，首次失败后等待 1 秒，再失败等待 2 秒，随后等待 4 秒。第 4 次处理仍失败才转入 DLT。等待时间合计约 7 秒，不含处理耗时。中途成功就正常结束。异常类型变化本身不会重置计数，分区换线程的情形见第 7 节。

**死信写到哪里？如果写失败呢？**

- 目标为 `inventory.adjustment.approved.dlt`，初始化脚本配置 3 个分区、保留 30 天，目标分区号沿用源分区号。保留原 Key、消息体和源 Topic、Partition、Offset 等头信息，便于定位。
- Aggregation 通过独立 OAuth 身份 `aggregation-kafka-dlt` 写入，ACL 仅授予目标 Topic 的 Write 和 Describe。普通消费身份与死信写入身份分开。
- 等待 DLT 发送结果。发送失败要向错误处理器报告，不能把源记录当成已经成功转移。此时分区仍可能阻塞。
- DLT 写入成功后才允许源消费进度越过失败记录。若此时源 Offset 提交又失败，DLT 里也可能出现重复。进入 DLT 仅表示隔离成功，业务明细仍未入库。自动回放和人工审查尚未实现。

**当时用户问“看样子 DLQ 成功了是吗”，依据是什么？**

隔离环境使用真实 Kafka、OAuth 和临时 MySQL，按相同 Key 依次发送三条记录。

| 输入 | 观察到的结果 |
| --- | --- |
| 损坏的 JSON | 只处理一次，直接进入 DLT |
| 格式合法、数量为 5，测试库故意用 CHECK 拒绝 | 经重试进入 DLT，重试次数出现第 7 节的现象 |
| 数量为 6 的正常记录 | 后续消费继续，成功写入明细 |

核对了两条死信的 Key 和内容，源消费组提交位置为 3，Lag 为 0。主要路由验证成功。严格断言“数据库失败总共只出现 4 次”的测试未通过，用户决定停止继续跑该轮联调。不能把这次结果记为全部端到端断言通过。

配置单元测试另行覆盖了直接转死信、连续重试耗尽和死信发送失败不算恢复。以上描述的是代码及隔离测试结果。当时日常开发环境尚未切换新版 Auth、Aggregation 和 DLT 初始化配置，部署步骤见 [启动说明](KAFKA_SETUP.md)。

<a id="case-7"></a>
## 7. Rebalance 为什么会让重试次数重新开始

**测试中看到了什么？**

同一条数据库失败记录的尝试序号为 `1 → 1 → 2 → 3 → 4`。第一轮只出现一次，随后又从 1 开始。重试进度保存在消费线程内，尚未提交的源记录换到另一个线程处理时，原线程的计数不会自动跟过去。

**为什么会发生 Rebalance？**

消费者加入或退出、服务重启、实例失联、处理时间太久等都可能导致消费组重新分配分区。当时的推测是测试启动期间多个 Consumer 陆续加入，分区在处理期间转移。日志能说明计数重新开始，无法仅凭这串序号确定具体由哪个成员触发。下面是解释机制的例子，并非当时逐个成员的实测分配。

| 阶段 | Consumer A | Consumer B | Consumer C |
| --- | --- | --- | --- |
| C 加入前 | P0、P1 | P2 | 未加入 |
| C 加入后 | P0 | P2 | P1 |

假设 A 对 P1 上的一条记录已经做过首次处理和 2 次重试。C 接手时只能看到消费组已提交的位置，看不到 A 内存里的重试次数。C 可以从首次处理开始，再重试 3 次。合计两轮首次处理、5 次重试，共 7 次处理。这个示例与上面观察到的 5 次处理使用了不同的切换时点。

**需要持久化重试计数吗？**

用户判断偶发重分配属于暂时现象，接受当前行为。保留线程内计数，不加数据库表，也不追求跨进程严格限制为 3 次重试。若频繁出现，异常记录可能迟迟无法转入 DLT，届时再结合组成员变化、分区归属和 Lag 排查。正常消息在分区转移时也可能重放，因此还需要第 8 节的幂等机制。

<a id="case-8"></a>
## 8. MySQL 已经提交，Kafka Offset 提交失败

**如果在这两个动作之间宕机，会发生什么？**

假设分区 P0 的消费组提交位置为 42，表示下一条应读取 Offset 42。该记录是 E1，数量 5。

| 步骤 | 数据库 | Kafka 消费进度 |
| --- | --- | --- |
| 读取 Offset 42 | 尚无 E1 | 42 |
| Repository 提交事务 | E1 一条，数量 5 | 42 |
| 提交 Offset 前宕机，或提交没有生效 | E1 仍然存在 | 42 |
| 新监听器重新读取 42 | 确认完全相同，保留原行 | 成功返回后可提交 43 |
| Offset 43 是同门店同商品的新审批 E2，数量也是 5 | 两条独立明细，数量合计 10 | 成功返回后可提交 44 |

**为什么关掉自动提交？能不能先提交 Offset 再写库？**

若先把进度推进到 43，随后数据库事务失败，重启时可能直接从 43 开始，遗漏 E1。现有配置 `enable-auto-commit=false`、`ack-mode=record`。监听器调用带 `@Transactional` 的 Repository，数据库事务提交后才返回。正常路径由容器随后提交进度。两个提交之间仍有窗口，因此必须允许重复读取并保证重复处理安全。

**只用 eventId 就够了吗？同一个 ID 发来不同内容怎么办？**

`approved_adjustments` 使用 event_id 主键，operation_id 和 request_id 各有唯一约束。Repository 直接 INSERT。若命中重复键，则按 event_id 和 event_version 查询，使用 `FOR SHARE` 读取已存在行并比较业务数据。

| 重放内容 | 判定与结果 |
| --- | --- |
| eventId、事件版本及业务数据一致 | 幂等成功，不新增、不更新数量，不重置已有 batch_id |
| eventId 相同，数量、审批版本或其他明细字段改变 | 内容冲突，转 DLT，保留原行 |
| eventId 不同，但复用了 operationId 或 requestId | 不能证明是原事件重放，转 DLT |
| 同一门店和商品，三种 ID 均为新值 | 合法新审批，正常插入 |

业务数据比较涵盖申请和操作 ID、员工、经理、门店、商品、调整类型、数量、描述、批准状态、审批版本、提交和决定时间。这里的“一致”按事件版本及业务字段判断，不逐字节比较 JSON，也不把 Kafka Offset 或外层 occurredAt 作为去重字段。

**用户要求实现后，具体改了什么？**

检查发现数据库约束、短事务、冲突核对及提交顺序已经具备。新增了 `redeliveryAfterDatabaseCommitWithoutOffsetCommitCountsAdjustmentOnce` 回归测试，使用真实临时 MySQL，第一次提交后创建新监听器，再传入同一个分区和 Offset 的记录。确认仍为 1 行、合计 5。继续传入下一条独立审批，确认 2 行、合计 10。

本轮 Aggregation 共 23 项测试通过，包含并发重放、保留已有批次、内容冲突、Key 错误及数据库失败后重新处理。该新增用例模拟了 Offset 未提交后的重投，没有实际让 Kafka 提交请求失败。第 6 节的独立端到端测试不在这 23 项中。

### 回看第 2、7、8 个问题，重复到底发生在哪里

| 问题 | Kafka 日志 | 消费者看到什么 | 当前处理 |
| --- | --- | --- | --- |
| 2. 发送结果不确定 | 同一 E1 可能占用两个 Offset | 两条记录携带同一事件 | 原事件快照与数据库幂等 |
| 7. 分区重新分配 | 不需要新增记录 | 换线程再次处理未完成记录，计数可能重置 | 接受偶发重试增加 |
| 8. 数据库提交后消费进度没推进 | 同一个 Offset 仍可读取 | 数据库已有 E1，监听器再次收到它 | 核对后正常返回，明细只保留一次 |

## 对照代码和测试

- Approval 的[本地事务与迁移](adjustment-approval-service/OUTBOX_IMPLEMENTATION.md)、[调度与退避](adjustment-approval-service/src/main/java/com/libo/inventory/approval/kafka/outbox/KafkaOutboxScheduler.java)、[领取和状态回写](adjustment-approval-service/src/main/java/com/libo/inventory/approval/kafka/outbox/KafkaOutboxRepository.java)、[Publisher](adjustment-approval-service/src/main/java/com/libo/inventory/approval/kafka/publisher/AdjustmentApprovedPublisher.java) 和[参数默认值](adjustment-approval-service/src/main/resources/application.properties)。
- Kafka 的[容器配置](compose.yaml)和[Topic、保留期及 ACL 初始化](kafka/init.sh)。
- Aggregation 的[消费参数](adjustment-aggregation-service/src/main/resources/application.properties)、[监听器](adjustment-aggregation-service/src/main/java/com/libo/inventory/aggregation/kafka/AdjustmentApprovedListener.java)、[重试与死信处理](adjustment-aggregation-service/src/main/java/com/libo/inventory/aggregation/kafka/ApprovalDeliveryConfig.java)、[数据库约束](adjustment-aggregation-service/sql/init-aggregation.sql)和[幂等判断](adjustment-aggregation-service/src/main/java/com/libo/inventory/aggregation/repository/ApprovedAdjustmentRepository.java)。
- [消费配置测试](adjustment-aggregation-service/src/test/java/com/libo/inventory/aggregation/KafkaConsumerConfigurationTest.java)、[错误处理器测试](adjustment-aggregation-service/src/test/java/com/libo/inventory/aggregation/kafka/ApprovalDeliveryConfigTest.java)和[真实 MySQL 监听器集成测试](adjustment-aggregation-service/src/test/java/com/libo/inventory/aggregation/kafka/AdjustmentApprovedListenerIT.java)。
