# 库存查询的熔断与重试讨论记录

本文按讨论顺序整理问题、示例和最终决定。示例用于说明机制，实际测试范围见第 8 节。

**最终范围**　只对 Submission 请求 Inventory 的库存查询 GET 启用 Resilience4j 熔断和重试。熔断器名为 `inventory-query`。每个 Submission 实例独立统计，实例内不同员工、门店和商品的查询共享这一个熔断器。

## 1. 哪些地方值得加熔断？库存查询真的有人用吗？

最初讨论了 Circuit Breaker、API Gateway、Load Balancer 和 Saga。先做熔断，是因为项目里已经有同步 HTTP 调用。下游不可用时，上游线程可能一直等到超时。库存查询是独立的只读操作，适合先验证熔断和恢复行为。

| 调用链路 | 讨论结果 |
| --- | --- |
| Submission → Inventory | 只给员工主动查库存的 GET 接入熔断和重试 |
| Approval → Submission | 仅在 [SubmissionClient](adjustment-approval-service/src/main/java/com/libo/inventory/approval/client/SubmissionClient.java) 留 TODO。审批结果不确定时仍需对账 |
| Approval → Auth | 仅在 [SubmissionTokenExchange](adjustment-approval-service/src/main/java/com/libo/inventory/approval/security/SubmissionTokenExchange.java) 留 TODO，涉及 Token Exchange 和 Client Credentials |
| Submission → Auth | 换取库存查询 Token，不单独配置熔断或重试 |
| Approval、Aggregation → Kafka | 保留 Producer 和 Outbox 原有重试机制 |

以员工查询门店 1 的商品 101 为例，两个接口的路径不同。

~~~text
员工 → Submission 8081   GET /api/stores/1/products/101/inventory
       InventoryQueryController
       InventoryQueryServiceImpl  校验参数、员工身份和门店权限
       InventoryClientImpl        检查熔断状态，换取委托 Token
     → Inventory 8084    GET /api/stores/1/products/101
       ProductController          查询商品和库存
~~~

Submission 返回商品信息、库存数量 quantityOnHand 和补货阈值 reorderPoint 等。提交 Adjustment、批准、拒绝及夜间汇总没有自动调用这个查询。Inventory 故障直接影响主动查询。若大量查询同时占用 Submission 线程，其他接口仍可能受到间接影响。

## 2. 这条链路原来有 OAuth2 吗？

检查时发现，员工访问 Submission 已有 JWT 和门店校验，但下游请求未带 Token，Inventory 也没有对应的资源服务器校验。讨论后先补齐服务间授权，再接入熔断。

1. 员工使用面向 Submission 的 Token，委托所需原始权限为 `submission.access`。
2. 熔断器放行后，Submission 通过 [TokenExchangeClient](common/common-security/src/main/java/com/libo/inventory/common/security/client/TokenExchangeClient.java) 向 Auth 发起一次 Token Exchange，目标为 `inventory-service`，仅申请 `inventory.read`。
3. [InventorySecurity](inventory-service/src/main/java/com/libo/inventory/config/InventorySecurity.java) 复用公共 Bearer 验证和用户身份解析，检查 JWT、受众、员工角色、委托方、Scope 和目标门店。直接携带面向 Submission 的员工 Token 不能替代委托 Token。

Auth 不可用时，Inventory 可能完全正常。换取 Token 失败会按授权或依赖故障处理，不消耗库存请求的重试次数，也不计入熔断成功或失败样本。熔断已经打开时连 Token 也不申请。

## 3. 最初的 Circuit Breaker 里有 Retry 吗？

第一版只有熔断、超时和降级。后来单独加入 HTTP Retry。四种机制各自回答一个问题。

| 机制 | 解决的问题 | 当前做法 |
| --- | --- | --- |
| Timeout | 单次请求愿意等多久 | Inventory HTTP 连接超时 3 秒，读取超时 5 秒 |
| Retry | 这一次业务请求还能不能再试 | 符合条件时最多再试 2 次 |
| Circuit Breaker | 最近很多请求都失败，还要不要继续调用 | 根据最近的业务结果决定是否放行新请求 |
| Fallback | 无法拿到可靠库存时告诉员工什么 | HTTP 503，错误码 `INVENTORY_SERVICE_UNAVAILABLE`，不虚构库存为零 |

例如 Inventory 短暂重启，第一次响应 503，第二次成功，员工仍能看到库存。如果 Inventory 长期离线，仅限制单次请求的重试次数仍会让每位员工发起新的尝试。熔断器让后续请求暂时快速失败。

## 4. CLOSED、OPEN、HALF_OPEN 写在哪里？什么时候切换？

状态机和统计由 Resilience4j 实现。[HttpCircuitBreakers](common/common-http/src/main/java/com/libo/inventory/common/http/HttpCircuitBreakers.java) 创建命名实例、配置策略并记录状态转换。Submission 在 [application.properties](adjustment-submission-service/src/main/resources/application.properties) 设置具体参数。

| 状态 | 行为 | 转换条件 |
| --- | --- | --- |
| CLOSED，关闭熔断 | 允许正常请求。按次数统计最近 20 个有效结果 | 至少 10 个有效结果且失败率达到 50% 时进入 OPEN |
| OPEN，打开熔断 | 新请求直接降级，不访问 Auth 和 Inventory | 等待 30 秒后，下一次调用触发 HALF_OPEN |
| HALF_OPEN，半开探测 | 允许 3 次业务探测，名额用完时额外请求被拒绝 | 收集到 3 个有效结果后，失败率达到 50% 再次 OPEN，否则 CLOSED |

**为何第 10 次就可能触发，窗口不是 20 吗？** 20 是窗口容量，10 是开始计算的最少样本数。前 10 个有效结果中有 5 个最终失败，正好达到 50%，就会打开。若另有 4 次商品不存在的 404，这 4 次既不算成功，也不算失败。

**半开 3 次是自动重试 3 次吗？** 这 3 次来自新的业务请求。没有流量时不会主动发出 3 个定时请求。两次成功、一次失败时关闭熔断。一次成功、两次失败时重新打开。每次探测仍有自己的 Retry，因此 3 次探测在全部触发重试时最多可能产生 9 次库存 HTTP 尝试。

**100 个请求同时到达，能保证只放行前 10 个吗？** 不能。熔断器根据已经完成的调用结果做决定。打开前已放行的请求仍可继续执行。当前没有并发上限或跨实例共享状态，服务重启后也不会保留之前的统计。

## 5. 加入 Retry 后，为什么把熔断器放在外层？

后续加入了入口限流和共享重试预算。下图展示入口放行后的流程，实际重试还需要有剩余额度，详见 [Rate Limiter 讨论记录](RATE_LIMITER.md)。

~~~text
员工发起一次查询
  └─ Circuit Breaker 检查是否放行
      ├─ OPEN 或无探测名额 → 503
      └─ 放行 → Token Exchange 一次
          └─ Retry 仅包裹 Inventory GET
              ├─ 成功 → 返回真实库存
              ├─ 业务异常 → 保留原来的错误处理
              └─ 下游故障最终失败 → Fallback 返回 503
~~~

若一次查询依次收到 502、503、200，实际发出 3 个库存请求，复用同一个委托 Token，熔断器只记录 1 次成功。如果连续收到 3 个 503，熔断器只记录 1 次失败。这样不会因为单次业务请求内部重试就快速填满统计窗口。

**具体哪些错误会重试？**

| 情况 | HTTP Retry | 熔断统计及响应 |
| --- | --- | --- |
| 连接拒绝、连接超时、连接重置等匹配的网络异常 | 是 | 耗尽后记一次失败，返回 503 |
| Inventory 返回 502、503、504 | 是 | 按最终结果统计，耗尽后返回 503 |
| Inventory 返回 500 等其他 5xx | 否 | 记一次失败，返回 503 |
| 普通读取超时、空响应、无法解析的响应 | 否 | 作为下游调用失败处理，返回 503 |
| 400 参数错误、403 无权限、404 商品不存在 | 否 | 不计入统计，分别保留 400、403、404 |
| Inventory 返回 401 或其他未单独映射的 4xx | 否 | 不计入统计，沿用当前客户端的 503 映射 |
| Auth 换取 Token 失败 | 否 | 不计入统计。invalid_grant、invalid_scope 返回 403，其他授权服务故障通常返回 503 |
| 熔断器拒绝请求 | 否 | 不访问下游，直接返回 503 |

网络异常按实际异常类型判断。[HttpRetries](common/common-http/src/main/java/com/libo/inventory/common/http/HttpRetries.java) 检查 ResourceAccessException 的原因链中是否有 HttpConnectTimeoutException 或 SocketException。线程已中断时不重试。

首次调用加两次重试共 3 次。两段等待基准为 200ms 和 400ms，采用 2 倍指数退避并增加 ±20% 随机抖动，避免大量请求同时重试。实际等待约为 160～240ms、320～480ms。连接与读取超时针对单次尝试，整个请求还包含 Token Exchange、各次调用和退避时间。当前没有单独设置整个业务请求的总超时。

## 6. Kafka Outbox 也会重试到终止，它和熔断有什么区别？

这是讨论时反复追问的重点。关键是失败后暂停的范围，以及下一条新请求会发生什么。

| 对比 | Kafka Outbox Retry | 库存 HTTP Retry | 库存 Circuit Breaker |
| --- | --- | --- | --- |
| 记录对象 | 一条持久化事件 | 一次员工查询 | 当前实例的 inventory-query 调用结果 |
| 何时停止 | 首次发送及 10 次已记录重试都失败后转 FAILED | 最多调用 3 次，或遇到不可重试错误 | 达到阈值后暂时拒绝后续调用 |
| 新事件或请求 | 新事件仍可发送 | 新查询有自己的尝试次数 | OPEN 时新查询直接返回 503 |
| 重启后 | 数据库保留状态和重试进度 | 不恢复上一笔 HTTP 请求 | 内存统计重新开始 |
| 下游恢复后 | 已经 FAILED 的事件不会自动重发 | 用户可以再次查询 | 等待期过后由新请求触发半开探测 |

**例子**　Kafka 宕机时，消息 A 的重试间隔依次为 5、10、20、40、80、160 秒，之后 4 次各 300 秒。A 最终进入 FAILED，消息 B 仍会从首次发送开始。人工审查目前仅留 TODO。Kafka Producer 内部重试、Outbox 调度重试和 Consumer 死信重试也各自独立。

若有 10,000 条待发送消息，给发布链路加熔断可以减少无效发送，但还要决定暂停范围、恢复探测和租约处理。当前决定保留 Kafka 现有机制，未给 Kafka 或数据库增加熔断。更多细节见 [Kafka 故障讨论](KAFKA_CORNER_CASES.md#case-1)。

## 7. 哪些代码放在 Common，哪些留在 Service？

| 位置 | 职责 |
| --- | --- |
| [common-http](common/common-http/src/main/java/com/libo/inventory/common/http/) | ServiceRestClients 管连接和读取超时。HttpCircuitBreakers 管注册、默认参数、异常分类、状态日志和降级回调。HttpRetries 管重试条件、退避、抖动和日志 |
| Resilience4j | 维护状态机、滑动窗口、失败率、半开许可和重试执行 |
| [Submission 启动类](adjustment-submission-service/src/main/java/com/libo/inventory/submission/AdjustmentSubmissionApplication.java) | 注册两个公共配置类 |
| [InventoryClientImpl](adjustment-submission-service/src/main/java/com/libo/inventory/submission/client/impl/InventoryClientImpl.java) | 选择接口和策略名，确定调用顺序、业务错误映射及 503 降级内容 |
| [InventoryQueryServiceImpl](adjustment-submission-service/src/main/java/com/libo/inventory/submission/service/impl/InventoryQueryServiceImpl.java) | 在调用下游前校验参数和门店归属 |

Submission 当前配置如下。引入 common-http 依赖本身不会给其他接口自动加熔断或重试。

~~~properties
common.http.circuits.inventory-query.sliding-window-size=20
common.http.circuits.inventory-query.minimum-number-of-calls=10
common.http.circuits.inventory-query.failure-rate-threshold=50
common.http.circuits.inventory-query.wait-duration-in-open-state=30s
common.http.circuits.inventory-query.permitted-number-of-calls-in-half-open-state=3
common.http.retries.inventory-query.max-attempts=3
common.http.retries.inventory-query.initial-delay=200ms
common.http.retries.inventory-query.multiplier=2
common.http.retries.inventory-query.jitter=0.2
~~~

排查时可搜索日志中的 `HTTP circuit inventory-query changed state` 和 `HTTP retry operation=inventory-query`。单看 503 无法区分 Auth 故障、下游失败或熔断拒绝。可结合状态转换、重试次数和下游请求记录定位。

## 8. 当时验证了什么？哪些决定暂缓？

第一版熔断接入时，Submission 和依赖模块共通过 158 项测试。加入 Retry 后，同一构建范围通过 161 项。这是两轮构建各自的总数，不能相加，也不代表全部都是熔断专项测试。

- [HttpCircuitBreakersTest](common/common-http/src/test/java/com/libo/inventory/common/http/HttpCircuitBreakersTest.java) 覆盖 50% 边界、忽略 4xx、半开成功恢复和不同熔断器互不影响。
- [HttpRetriesTest](common/common-http/src/test/java/com/libo/inventory/common/http/HttpRetriesTest.java) 覆盖连接失败、连接超时、502/503/504，以及 4xx、500、读取超时和无效响应不重试。
- [InventoryCircuitTest](adjustment-submission-service/src/test/java/com/libo/inventory/submission/client/impl/InventoryCircuitTest.java) 使用本地模拟 Auth 和 Inventory。为快速触发熔断，测试使用 2 个样本的窗口。第一笔查询两次失败后成功，第二笔连续失败三次，第三笔被熔断。共请求 Auth 2 次、Inventory 6 次。另一个用例验证 Auth 故障及 404 不触发熔断。

上述结果来自此前的测试记录，未做真实多服务故障联调或压力测试。配置值是当前选择，尚未由生产流量验证。

**慢调用要不要单独熔断？** 讨论过库存查询从 50ms 变成 4 秒、仍返回 200 的情况。此时没有达到 5 秒读取超时，失败率也可能为零，但线程占用会增加。曾建议将超过 2 秒的调用视为慢调用，比例达到 50% 时熔断。用户决定维持现状，未配置这组阈值。

**其他暂缓项**　未增加 Bulkhead 并发隔离、跨实例状态共享、动态调参、专门的监控告警或写操作自动重试。Rate Limiter 用于限制请求量，留作独立议题。
