# Grafana 阶段总结与问题记录

**2026-12-16 · Docker Desktop Kubernetes · monitoring 命名空间**

五个微服务共用一个 [Inventory 微服务监控 Dashboard](http://127.0.0.1:3000/d/inventory-overview)。已通过 Grafana 数据源查到五个服务的 `up=1`，并用库存读取和审批消息两条链路验证面板。下文记录当时的实测结果，历史曲线能否回看取决于 Prometheus 的保留期。

**夜间汇总前需处理的测试数据**　本次 Kafka 测试保留了 600 条待汇总记录，描述以 `kafka-e2e-1797443225318-` 开头。启用夜间批次前应先决定如何排除或清理这些数据，避免混入后续汇总。详见第 6 节。

## 1. 如何打开和维护面板？

若地址无法访问，在 PowerShell 中运行下面的命令，保持窗口打开。该转发仅监听本机回环地址，Pod 更换或转发进程退出后需重新建立。

~~~powershell
kubectl --context docker-desktop -n monitoring port-forward --address 127.0.0.1 service/monitoring-grafana 3000:80
~~~

使用 `admin` 登录。开发环境管理员密码已手动修改，Helm Secret 中的初始密码可能已失效。仓库不记录明文密码。匿名访问和自行注册均已关闭。

| 文件 | 用途 |
|---|---|
| [本地 Grafana 操作说明](k8s/monitoring/README.md) | 登录、端口转发、安装和更新命令 |
| [prometheus-values.yaml](k8s/monitoring/prometheus-values.yaml) | Helm 参数、持久化、数据源和面板加载方式 |
| [inventory.json](k8s/monitoring/inventory.json) | 16 个面板、PromQL、筛选变量和布局 |
| [actuator.properties](common/common-monitor/src/main/resources/inventory/actuator.properties) | 启用 HTTP 服务端耗时 Histogram |
| [PodMonitor](k8s/monitoring/pod-monitor.yaml) 和 [NetworkPolicy](k8s/monitoring/network-policy.yaml) | 发现采集目标，限制访问微服务管理端口的来源 |

面板 UID 为 `inventory-overview`，默认最近一小时，每 15 秒刷新一次。先选服务，再选 Pod，默认均为全部。多选服务时，顶部 P95 会合并所选请求，下方折线图按服务分别计算。排查某个实例时，先缩小到单个服务再比较 Pod。

面板由文件管理，网页编辑已关闭。修改 JSON 后按操作说明更新 `inventory-grafana-dashboard` ConfigMap。等待 Kubernetes 同步挂载文件，Grafana 每 30 秒检查一次，再刷新页面。单独更新面板无需重启业务服务。

## 2. Grafana、Prometheus 和 Micrometer 怎样分工？

~~~text
浏览器 → 本机 3000 端口 → Grafana → Prometheus 查询接口
                                      ↓ 读取历史样本
                                Prometheus 时序存储
                                      ↑ 每 15 秒采集
                        各 Pod 的 /actuator/prometheus
                                      ↑
                        Micrometer 计数器、计时器和分桶
~~~

Micrometer 在应用内记录数据，Actuator 暴露指标，Prometheus 拉取、存储并执行 PromQL。Grafana 传入时间范围和筛选条件，展示返回的结果。当前没有必须在 Grafana 内单独计算的业务指标。跨数据源合并、字段整理等需求出现时再考虑 Transformations。

沿用 [Prometheus 阶段](PROMETHEUS.md) 的 Helm Release `monitoring` 和 Chart `kube-prometheus-stack 96.3.0`。启用 Grafana 后，数据源 UID 为 `prometheus`，Grafana 服务端通过集群内地址访问：

~~~text
http://monitoring-kube-prometheus-prometheus.monitoring.svc.cluster.local:9090
~~~

Grafana 使用 ClusterIP、Recreate 策略和独立的 1 GiB 本地卷保存用户与设置。Prometheus 的 5 GiB 卷负责时序数据。Grafana 无需直接访问五个服务的管理端口，也无需在本机额外转发 Prometheus。

## 3. 16 个面板分别能说明什么？

| 编号 | 面板 | 解读 |
|---|---|---|
| 1 | 采集成功的实例 | 对所选目标的 up 求和。目标消失时还需对照预期副本数 |
| 2 | HTTP 请求速率 | 所选服务每秒请求数之和。跨服务调用会分别计入各服务 |
| 3 | HTTP P95 | 合并所选服务和实例的分桶后估算 |
| 4 | 近 1 小时审批通过量 | 对每条审批计数序列计算一小时增量后求和，固定窗口，仅 Approval 提供 |
| 5 | 采集状态 | 每个 Pod 的 up。1 表示能采集，0 表示采集失败 |
| 6 | HTTP 请求速率 | 按服务查看 QPS |
| 7、8 | HTTP P95、P99 | 按服务查看尾部延迟，包含成功和失败请求 |
| 9 | HTTP 平均耗时 | 各服务的累计耗时增长速率除以请求数增长速率 |
| 10 | HTTP 5xx 错误率 | 5xx 请求占比。401、403、404、429 均不计入 |
| 11 | 进程 CPU 使用率 | 每个应用 JVM 进程的 CPU 使用率。浏览器和 IDE 只会间接产生资源竞争 |
| 12 | JVM 已用堆内存 | 按 Pod 汇总各堆内存池，单位为字节 |
| 13、14 | 数据库活跃连接、等待连接的线程 | 按服务汇总 HikariCP 指标，仅覆盖提供这些指标的实例 |
| 15 | Kafka 消费速率 | 按服务统计指定审批 Topic 的每秒消费记录数 |
| 16 | Kafka 客户端最大 Lag | 取各服务客户端滞后指标的最大值，不能据此判断消费组已提交进度 |

首次校验时 16 条 PromQL 都能执行，15 条返回数值，客户端 Lag 当时为 NaN。无请求增量时，平均耗时和百分位也可能没有数据。缺失值不能直接当作零。审批计数的事务提交时机见 [Actuator 阶段记录](ACTUATOR.md)。

## 4. 为什么开启 HTTP Histogram？

原始 HTTP 指标提供请求次数、累计耗时和最大值，缺少请求分布。若保存了每次请求的耗时，也可以直接排序求百分位。本项目要支持多副本聚合，因此选择在 common-monitor 中统一开启 HTTP 耗时分桶。

~~~properties
management.metrics.distribution.percentiles-histogram.http.server.requests=true
~~~

例如 Pod A 有 980 次请求，每次 100 ms。Pod B 有 20 次请求，每次 2 秒。合并排序后第 990 个请求耗时 2 秒。直接平均两个 Pod 的 P99 得到 1.05 秒，按请求数加权得到 138 ms，两种结果都无法反映整体 P99。

按服务计算 P99 的面板查询如下。将 0.99 改为 0.95 即可计算 P95。

~~~promql
histogram_quantile(
  0.99,
  sum by (job, le) (
    rate(http_server_requests_seconds_bucket{
      namespace="inventory", job=~"$service", pod=~"$pod"
    }[$__rate_interval])
  )
)
~~~

先对各实例的累计分桶求速率，再保留服务名和分桶上界 le 聚合，最后估算百分位。精度取决于分桶边界和样本量。直接在 Prometheus 查询时，可移除两个 Grafana 筛选变量并将速率窗口替换为 `[5m]`。

**验证过程**　公共配置随 JAR 打包，因此重新构建并滚动更新五个服务。对 Auth 访问 OIDC 配置接口，对其余四个服务访问业务端口根路径。首轮每个服务都观察到 69 条分桶序列，再次请求并等待采集后，五个服务均返回 P95、P99。部分根路径请求可能被拒绝，验证范围仅限计时、采集和查询。分桶会增加应用和时序存储开销，本阶段只为 HTTP 服务端请求开启。

## 5. 库存查询批量测试

请求经过 Gateway、Submission、Token Exchange 和 Inventory。开发库只有两名员工，每名员工每分钟限 30 次，无法在两分钟内正常完成 600 次查询。经确认每轮临时增加 13 名员工，总计 15 人轮流请求，目标约 5 QPS。两轮结束后均已删除各自新增的 13 个账号。

| 本机时间 | 门店 / 商品 | 实际结果 |
|---|---|---|
| 11:39:27–11:41:27 | 1 / 101 | 600 次 HTTP 404，Inventory 成功查询计数增量为 0 |
| 11:42:06–11:44:06 | 1 / 1 | 600 次 HTTP 200，Inventory 成功查询计数增加 600 |

第一轮误用了早期审批示例的商品 101。核对库存表后发现门店 1 只有商品 1 至 10。第二轮先确认第一笔返回 200，再发剩余 599 笔。两轮合计 1200 次只读请求，没有修改库存。第一轮即使全部失败，5xx 错误率面板也不会显示这些 404。

第二轮历时 119.92 秒。客户端实测平均 113.61 ms、P95 为 140 ms、P99 为 157 ms、最大值 438 ms。客户端测量覆盖网关与网络等开销，Grafana 按服务统计服务端耗时，且使用分桶估算。比较时需对齐窗口和请求范围。

## 6. Submission → Approval → Kafka → Aggregation 批量测试

**本机时间 11:47:32–11:49:48**。使用开发员工 1001 和经理 2001，通过 OAuth2 登录。门店为 1，商品 1 至 10 轮流提交，每条数量 1，类型 OTHER。首条走完整条链路并核对入库后，再发送其余 599 条。目标约为每秒 5 条申请，每条包含提交和审批两个业务请求。

| 核对点 | 实际结果 |
|---|---|
| Submission | 600 条 APPROVED |
| Approval | 600 条 HTTP 200，处理状态 COMPLETED |
| Kafka Outbox | 600 条 SENT，retry_count 全部为 0 |
| Aggregation | 600 条记录，600 个唯一 event_id，batch_id 全部为空 |
| 跨库一致性 | request_id、operation_id、event_id 及员工、经理、门店、商品、数量、描述、审批版本均匹配 |
| Prometheus | 审批通过累计值为 600。三个 Consumer 的标准标签读数分别为 240、240、120 |

本次验证到 Aggregation 入库为止，没有运行夜间汇总或下游发布。没有发现缺失或重复入库。唯一事件数不能单独证明 Kafka 没有重投。以下只读 SQL 可在 aggregation 库复核本次数据，不会触发批处理。

~~~sql
SELECT COUNT(*) AS total,
       COUNT(DISTINCT event_id) AS events,
       SUM(batch_id IS NULL) AS unbatched
FROM approved_adjustments
WHERE description LIKE 'kafka-e2e-1797443225318-%';
~~~

## 7. 为什么入库 600 条，监控却累计了 1200 条？

从 Grafana 向上游排查，Prometheus 和 Aggregation 原始 Actuator 输出中都已存在两组序列。Broker 目录中实际业务 Topic 使用点号。项目使用的 Kafka Client 4.2.2 在 FetchMetricsManager 中对包含点号的 Topic 同时记录原名和下划线兼容标签。

| topic 标签 | Consumer 1 | Consumer 2 | Consumer 3 | 合计 |
|---|---:|---:|---:|---:|
| inventory.adjustment.approved | 240 | 240 | 120 | 600 |
| inventory_adjustment_approved | 240 | 240 | 120 | 600 |

原查询对两组速率求和，得到两倍的消费速率。讨论过更改 Topic 命名、Micrometer 过滤、Prometheus 采集时过滤。最终只修改面板 15 的查询，保留原始数据和既有消息链路，并使历史曲线也按相同规则重新计算。

~~~promql
sum by (job) (
  rate(kafka_consumer_fetch_manager_records_consumed_total{
    namespace="inventory", job=~"$service", pod=~"$pod",
    topic="inventory.adjustment.approved"
  }[$__rate_interval])
)
~~~

复查时，筛选后的累计值为 600，一分钟速率峰值从约 10.71 降至 5.36 条/秒。Prometheus 中两套序列仍然存在。今后增加其他 Topic 或编写告警规则时，应明确选择真实 Topic，避免按下划线一刀切，以免误删合法名称。

## 8. 部署故障与后续边界

| 现象 | 原因和处理 |
|---|---|
| Helm 等待 12 分钟后超时 | 首次拉取 Grafana 13.4.0 镜像较慢。检查节点镜像层确认下载仍在推进。使用相同配置重试，复用已下载数据，最终 Release 修订版本 3 为 deployed |
| 页面中文全是问号 | 本地 JSON 正常，ConfigMap 和 Grafana API 返回的标题已变为问号。Windows PowerShell 管道同时指定 UTF-8 读写编码后重新发布，逐项验证了标题、16 个面板名称和筛选标签 |
| 服务健康但某些图为空 | 先核对服务和 Pod 筛选、时间范围、指标是否由该服务提供，再看窗口内是否有足够的采样和请求增量 |
| 审批通过量和库中数量存在小幅差异 | 面板用 increase 对固定一小时的采样窗口做估算，精确核对应按批次查询业务库 |

**暂缓事项**　401、403、429 和其他 4xx 专项面板，熔断、重试与限流专项指标及多副本压力验证均未实施。独立 [Alertmanager](ALERTMANAGER.md) 已启用，仅验证了 Inventory 服务不可用告警。消费组 Lag 仍待 Kafka Exporter 提供指标。

**追踪阶段更新**　已接入 OpenTelemetry Java Agent 和 Jaeger，Grafana 支持按服务和 Trace ID 查询。本项目不接入 Loki。详见 [分布式追踪阶段总结](TRACING.md)。
