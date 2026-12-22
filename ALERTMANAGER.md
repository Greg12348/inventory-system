# Alertmanager 告警配置、测试与排障记录

**2026-12-16 · Docker Desktop Kubernetes · monitoring 命名空间**

项目使用独立的 [Alertmanager UI](http://127.0.0.1:9093/#/alerts) 查看活动告警。四条自定义规则已加载，仅对 Inventory 做过一次服务不可用测试。告警已解除，Inventory 已恢复到 1/1 就绪。

## 1. 告警如何到达页面

Prometheus 采集指标，按 PrometheusRule 定期计算条件。条件首次成立时进入 Pending，连续满足指定时间后进入 Firing，Prometheus 再将告警发送给 Alertmanager。Alertmanager 负责分组、去重、静默和通知路由。Grafana 继续用于对照指标和调用链。

现有 kube-prometheus-stack 96.3.0 已包含 Alertmanager。通过 [Helm 配置](k8s/monitoring/prometheus-values.yaml) 启用了独立实例 v0.35.1，保留 `defaultRules.create: false`。接收器 `ui-only` 没有配置邮件、Slack 或 Webhook，因此需要主动查看页面。没有启用 Grafana 托管告警。

服务为 ClusterIP。如本机页面无法打开，在 PowerShell 中启动转发并保持窗口打开。

~~~powershell
kubectl --context docker-desktop -n monitoring port-forward --address 127.0.0.1 service/monitoring-kube-prometheus-alertmanager 9093:9093
~~~

## 2. 仅配置四条规则

[alert-rules.yaml](k8s/monitoring/alert-rules.yaml) 是单独应用的 PrometheusRule，标签 `release: monitoring` 与 Prometheus 的规则选择器匹配。重建环境时，完成 Helm 部署后执行以下命令。

~~~powershell
kubectl --context docker-desktop apply -f k8s/monitoring/alert-rules.yaml
~~~

| 规则 | 判定条件 | 持续时间 | 验证情况 |
|---|---|---|---|
| InventoryServiceDown | 五个服务分别判断，某服务全部采集目标失败或全部消失 | 10 秒 | Inventory 触发和恢复均通过 |
| InventoryApiHighErrorRate | 按服务统计最近 5 分钟 HTTP 5xx 请求速率占比，排除 Actuator，超过 5% | 5 分钟 | 已加载，未模拟故障 |
| InventoryJvmHighHeap | 每个 Pod 的 JVM 已用堆内存除以有效堆上限，超过 90% | 5 分钟 | 已加载，未模拟故障 |
| InventoryKafkaConsumerLag | 消费组 adjustment-aggregation-service 在 inventory.adjustment.approved 各分区的非负 Lag 合计超过 1,000 条 | 5 分钟 | 已加载，缺少指标，未测试 |

**Kafka 待办**　部署 Kafka Exporter 后核对 `kafka_consumergroup_lag`、消费组和主题标签。当前 Kafka 客户端的 records lag 与基于已提交 Offset 的消费组积压口径不同。没有数据时规则也会显示 inactive，不能据此判断积压为零。

## 3. Inventory 单项实测

仅在本地将 inventory-service 从 1 个副本缩至 0。保留活动告警约 30 秒供查看后，恢复到原副本数。没有对其余三项做故障注入。

| 本地时间 | 观测结果 |
|---|---|
| 15:44:08 | 已缩容，Prometheus 仍显示 inactive |
| 15:44:31 | 首次观察到 Pending |
| 15:44:41 | 进入 Firing，Alertmanager 收到活动告警 |
| 15:45:36 | Deployment 1/1 就绪，Prometheus 的 up 恢复为 1，活动告警消失 |

**为什么等了约 33 秒才看到告警？** 10 秒从 Prometheus 判定条件成立时起算。本次从缩容到观察到 Pending 约 23 秒，随后 Pending 到 Firing 正好 10 秒。PodMonitor 每 15 秒采集，服务可用性规则每 5 秒计算，目标发现和消失也需要时间。其余三条规则每 15 秒计算。

**为什么同时使用 up 和 absent？** 一个实例失败但另一个仍可采集时，按服务取最大值仍为 1。缩容至零后，目标可能从服务发现中消失，查询不到任何 up 序列。为每个预期服务加上 absent 才能覆盖这个情况。

## 4. 收到告警后如何排查

以本次告警为例，在 Alerts 页面找到 `InventoryServiceDown`，读取 `namespace=inventory` 和 `job=inventory-service` 确定排查范围。结合 StartsAt 选择 Grafana 时间窗口，向前多看几分钟。summary 中的 “No reachable metrics target” 表示没有可达的指标采集目标，单凭这条告警无法确认业务进程已经退出。

1. 检查 Deployment 期望副本数、就绪副本数和 Pod 状态。这次的直接原因是人为缩容至零，恢复原副本数即可。
2. 如果期望副本数正常，查看 Pod 事件、探针失败、重启次数及上次退出原因，例如 OOMKilled。若 Pod 正常运行，继续检查管理端口 9090、PodMonitor 标签和网络策略。
3. 在 Grafana 对照 CPU、堆内存、请求量和错误率。若仍有请求进入服务，可用 Jaeger 查看慢调用，结合容器日志确认异常。缩容至零后没有运行中的 Pod 可供读取日志。
4. 恢复后确认副本就绪、采集成功且告警消失。Alertmanager 的活动列表不保留完整历史。需要复盘时，在 Grafana Explore 选择 Prometheus，使用下方范围查询并选中故障时段。

~~~powershell
kubectl --context docker-desktop -n inventory get deployment inventory-service
kubectl --context docker-desktop -n inventory get pods -l app=inventory-service
kubectl --context docker-desktop -n inventory describe pods -l app=inventory-service
kubectl --context docker-desktop -n inventory logs deployment/inventory-service -c inventory --since=15m
~~~

~~~promql
ALERTS{alertname="InventoryServiceDown",job="inventory-service"}
~~~
