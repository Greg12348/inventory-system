# 库存查询的 Rate Limiter 讨论记录

**K8s 更新**　库存查询 API 总额度已交给 Envoy Gateway 和 Redis，员工与重试额度仍由各 Submission 实例管理。实际请求扣额验证已跳过。部署和验证边界见 [K8s 记录第 9 节](KUBERNETES_API_GATEWAY.md)。

**原始单实例方案**　以下记录适用于未启用网关限流开关的运行方式。只对员工主动调用 Submission 的 `GET /api/stores/{storeId}/products/{productId}/inventory` 启用双层入口限流，并为下游 Inventory GET 单独设置重试预算。

| 规则 | 当前上限 | 额度用完时 |
| --- | --- | --- |
| 员工级 | 同一员工最近 60 秒放行 30 次 | 拒绝新查询，返回 429 |
| API 级 | 所有员工最近 1 秒合计放行 100 次 | 拒绝新查询，返回 429 |
| Retry Limiter | 所有员工最近 1 秒合计额外重试 20 次 | 停止重试，保留下游失败，返回 503 |
| Retry 最大尝试次数 | 每次查询最多调用 Inventory 3 次，含首次 | 最后一次仍出现可重试故障时返回 503 |

## 1. 为什么先给库存查询限流？

一次查询可能涉及换取委托 Token、调用 Inventory 和访问数据库。员工反复点击或脚本异常时，短时间内会重复触发整条链路。库存查询是只读操作，用户可以稍后再查。登录、提交 Adjustment、Approve / Deny 和待审批列表都讨论过，本次没有接入这些接口。

**有了 Circuit Breaker 还需要限流吗？** Inventory 正常响应时，熔断器可以一直处于 CLOSED，流量仍可能超过服务容量。入口限流在调用下游之前控制放行数量。熔断器根据下游调用结果决定是否继续放行。两者的判断依据和错误响应不同，详见 [Circuit Breaker 讨论记录](CIRCUIT_BREAKER.md)。

## 2. 只按员工限流够吗？两个额度如何一起算？

如果 1,000 名员工每人每分钟查询 30 次，合计每分钟可达 30,000 次，平均每秒 500 次。即使所有人都遵守个人上限，整体流量仍可能很高。因此增加了 API 共享额度。

| 场景 | 处理结果 |
| --- | --- |
| 员工 A 已用完 30 次，API 还有余量 | A 收到 429，员工 B 仍可使用自己的额度 |
| 100 名员工在最近 1 秒各查 1 次 | 第 101 名员工收到 429，个人额度保持不变 |
| 员工 A 切换到另一家有权限的门店或另一个商品 | 沿用 A 在该接口上的计数 |
| 两层都有余量 | 一起记账，各用 1 次。后续熔断、调用失败或重试都不会退回这次入口额度 |

最初举例时考虑过每个员工一个 Resilience4j RateLimiter，另设一个 API 限流器。分两次扣减需要处理第二层拒绝时第一层额度的回退。最终在 [HttpRateLimiters](common/common-http/src/main/java/com/libo/inventory/common/http/HttpRateLimiters.java) 中为每个操作维护一个滑动窗口，在同一把锁内完成两层检查和记账。任一层拒绝都不扣额度，也不等待额度恢复。

**超额后等一秒就行吗？** API 记录满 1 秒就到期，员工记录满 60 秒才到期。例如 A 在 10:00:00 集中用完 30 次，到 10:00:01 仍会被拒绝，约到 10:01:00 才能再次使用个人额度。分散发出的请求也会逐笔到期。其他员工可能抢先用完新释放的 API 额度。

## 3. 限流在调用链的哪一步？

~~~text
员工 → OAuth2 验证 → 参数、员工角色和门店权限校验
  └─ 员工与 API 额度一起检查
      ├─ 拒绝 → 429 RATE_LIMIT_EXCEEDED
      └─ 放行 → Circuit Breaker
          ├─ 熔断拒绝 → 503
          └─ 放行 → Token Exchange 一次 → 首次 Inventory GET
              └─ 可重试故障且还有尝试次数 → 退避 → 检查重试预算
                  ├─ 有额度 → 再发一次 GET，复用 Token
                  └─ 无额度 → 抛回最近一次下游异常 → 503
~~~

[InventoryQueryServiceImpl](adjustment-submission-service/src/main/java/com/libo/inventory/submission/service/impl/InventoryQueryServiceImpl.java) 从认证身份获取员工 ID。越权请求不占额度，入口被限流的请求不会进入熔断统计，也不会换取 Token。入口拒绝由 [RateLimitExceededException](common/common-exception/src/main/java/com/libo/inventory/common/exception/RateLimitExceededException.java) 和 [ApiExceptionHandler](common/common-exception/src/main/java/com/libo/inventory/common/exception/ApiExceptionHandler.java) 统一转换为 429。

## 4. 已经限制了每秒 100 次，为什么还要限制重试？

如果一批 100 次查询都遇到可重试故障，每次最多尝试 3 次，这批查询最多产生 300 次 Inventory 调用。这个数字描述整批调用量，具体发送时间取决于响应耗时和退避。熔断可以拦截后续查询，但已经放行的查询仍可能继续重试。

| 讨论方案 | 取舍 |
| --- | --- |
| 单独限制重试，已采用 | 首次查询不争抢重试额度，所有员工共同限制额外流量 |
| 首次调用和重试共用同一额度 | 能直接限制下游尝试总量，重试也会挤占新查询的机会 |
| 降低每个请求的最大尝试次数 | 配置简单，大量请求同时失败时仍会集中重试 |

**重试预算是个人的还是全局的？** 同一实例、同一操作下所有员工共享。比如最近 1 秒内 A、B、C 的多笔查询分别用了 8、7、5 次重试，D 仍可在入口放行后发起首次查询。若 D 也失败，退避结束时预算仍然用完，就停止重试。

入口统计的是放行时间，重试统计的是额外尝试前的时间。Token Exchange 和网络延迟会改变实际发送时间，因此不能把两项配置相加当成 Inventory 每秒严格最多收到 120 次调用的保证。

## 5. 单次重试上限和共享预算，哪个先起作用？

两项都要满足。Resilience4j 先判断异常类型和剩余次数，符合条件时执行指数退避和抖动。[HttpRetries](common/common-http/src/main/java/com/libo/inventory/common/http/HttpRetries.java) 随后调用 [RetryLimiter](common/common-http/src/main/java/com/libo/inventory/common/http/RetryLimiter.java) 检查最近 1 秒的重试记录。预算耗尽时不会再排队等下一秒。

| 同一次查询的结果 | 入口各扣 | 重试扣减 | 熔断器统计 |
| --- | --- | --- | --- |
| 首次 503，重试 503，再次重试成功 | 1 | 2 | 1 次成功 |
| 连续三次 503，共享预算仍有剩余 | 1 | 2 | 1 次失败 |
| 首次 503，准备重试时预算已空 | 1 | 0 | 1 次失败 |
| 首次 503，第一次重试也为 503，第二次重试无额度 | 1 | 1 | 1 次失败 |

预算不足时，[InventoryClientImpl](adjustment-submission-service/src/main/java/com/libo/inventory/submission/client/impl/InventoryClientImpl.java) 的降级处理保留异常原因，对外返回 `503 INVENTORY_SERVICE_UNAVAILABLE`。员工已经通过入口检查，此时失败的原因是库存服务调用未成功。可重试异常清单见 [熔断与重试第 5 节](CIRCUIT_BREAKER.md#5-加入-retry-后为什么把熔断器放在外层)。

## 6. 哪些配置由 Submission 决定？

通用的计数、过期清理、并发控制、重试预算和 429 处理放在 common。Submission 负责选择接口、认证身份和具体阈值，由 [启动类](adjustment-submission-service/src/main/java/com/libo/inventory/submission/AdjustmentSubmissionApplication.java) 注册组件。[application.properties](adjustment-submission-service/src/main/resources/application.properties) 中的当前值如下。

~~~properties
common.http.rate-limits.inventory-query.user-per-minute=30
common.http.rate-limits.inventory-query.api-per-second=100
common.http.retries.inventory-query.retry-limit-per-second=20
common.http.retries.inventory-query.max-attempts=3
~~~

入口按操作保存最近 1 秒和 60 秒的放行记录，并按员工 ID 维护计数。后续请求进入时清理过期记录，员工计数归零即删除。按当前配置，每个实例的分钟窗口最多保留 6,000 条放行记录。重试预算单独维护，未配置预算的其他重试策略保留原有行为。

## 7. 当时验证了什么？

- [HttpRateLimitersTest](common/common-http/src/test/java/com/libo/inventory/common/http/HttpRateLimitersTest.java) 使用可控时间验证窗口边界和拒绝时不扣另一层额度。固定时间下并行申请 1,000 次，放行 100 次。
- [EmployeeAuthorizationTest](adjustment-submission-service/src/test/java/com/libo/inventory/submission/security/EmployeeAuthorizationTest.java)、[InventoryQueryServiceImplTest](adjustment-submission-service/src/test/java/com/libo/inventory/submission/service/impl/InventoryQueryServiceImplTest.java) 和 [InventoryQueryControllerTest](adjustment-submission-service/src/test/java/com/libo/inventory/submission/controller/InventoryQueryControllerTest.java) 分别覆盖越权不扣额度、限流后不调用 Inventory 和 429 错误码。
- 加入重试预算后，按要求只运行 [InventoryCircuitTest](adjustment-submission-service/src/test/java/com/libo/inventory/submission/client/impl/InventoryCircuitTest.java) 的 `retryBudgetRunsOutBeforeMaxAttempts`，1 个用例通过。测试用本地 HTTP 服务模拟 Auth 和 Inventory，将预算临时设为每秒 1 次，保留最多 3 次尝试。首次和第一次重试均收到 503，实际只调用 Inventory 两次。验证了最终状态、错误码和下游异常类型。

以上没有验证真实多实例部署或生产容量。当前额度是初始配置，尚未通过压测确定。

## 8. 剩余问题何时再讨论？

| 编号 | 问题 | 决定 |
| --- | --- | --- |
| 1 | 分布式限流 | 留到 Load Balancer / Redis。三个实例独立计数时，同一员工合计可能达到 90 次/分钟，API 合计 300 次/秒，重试合计 60 次/秒 |
| 2 | Retry 放大流量 | 已增加独立重试预算，限制额外调用量 |
| 3 | 瞬间突发 | 暂不处理。100 次请求仍可能集中在 10 毫秒内。讨论过令牌桶、漏桶及限制并发数的 Bulkhead |
| 4 | Retry-After | 暂不添加。若以后需要，可按两层窗口中较长的剩余等待时间给出建议 |
| 5 | 重启清空额度 | 当前接受，推进 Redis 时再评估 |
| 6 | 限流监控 | 留到 Monitor，分别统计员工、API 和重试预算的拒绝次数 |
| 7 | 锁竞争 | 留到压测。每个操作独立加锁，锁内只处理内存记录，不执行网络请求 |
| 8 | 动态调额 | 留到配置中心，当前通过修改配置并重启生效 |
