# Prometheus 阶段总结与问题记录

**后续进展**　当前 Helm 配置已启用 Grafana。首次部署时先创建面板 ConfigMap，再执行 Helm 安装。步骤见 [本地 Grafana](k8s/monitoring/README.md)。下文保留 Prometheus 阶段的配置记录。

**2026-12-16 · Docker Desktop Kubernetes · 本地开发环境**

五个微服务已由 Prometheus 每 15 秒采集一次。应用 NetworkPolicy 后，五个目标仍全部 `up=1`，普通业务 Pod 访问其他服务的 9090 端口均失败。已查到五个服务的 JVM 指标和 Approval 的审批计数。下一步是 Grafana。

本文接续 [Actuator 与 Micrometer 阶段总结](ACTUATOR.md)。下文的实际读数来自本次部署验证，方便后续对照。Grafana、Alertmanager 和 Kafka Exporter 尚未部署。

## 1. Actuator 和 Prometheus 怎么连接？

~~~text
inventory 命名空间                         monitoring 命名空间
每个微服务 Pod
  JVM、HTTP、数据库、Kafka 等
             ↓
  Micrometer + Prometheus Registry
             ↓
  GET :9090/actuator/prometheus  ← 定期拉取 ── Prometheus Server
                                              ├─ 时序数据 → 持久卷
                                              └─ PromQL 查询接口 ← Grafana（下一阶段）

  Pod 标签和命名端口 ← PodMonitor 选择规则 → Operator 生成采集配置
~~~

微服务不需要知道 Prometheus 地址。Prometheus 根据发现的目标，直接向每个 Pod 发送 HTTP GET。业务请求经过的 API Gateway 不参与采集。

以审批通过次数为例，两个端点读取的是同一个 Micrometer Counter。

| 入口 | 用途 |
|---|---|
| `/actuator/metrics/approval.approved` | 以 JSON 查看当前实例的单个指标 |
| `/actuator/prometheus` | 一次输出该实例暴露的多项指标，审批计数名为 `approval_approved_total` |
| Prometheus 查询接口 | 查询不同实例、不同时间的样本，支持分组和计算增量 |

例如相邻采集时刻的读数为 100、103、108，表示该实例在两个区间分别增加 3 次和 5 次。Pod 重启会重置累计值。多副本统计时先对每条时间序列计算增量，再汇总。按采集间隔得到的增量是估算值，审批审计仍以数据库记录为准。

## 2. 微服务侧改了什么？

所有服务复用 [common-monitor](common/common-monitor/pom.xml)，业务服务无需分别编写采集接口。

| 文件 | 变更 |
|---|---|
| [pom.xml](common/common-monitor/pom.xml) | 引入 `io.micrometer:micrometer-registry-prometheus`，版本由 Spring Boot 管理 |
| [actuator.properties](common/common-monitor/src/main/resources/inventory/actuator.properties) | 将 `prometheus` 加入原有的 health、info、metrics 暴露列表 |
| [ActuatorSecurityAutoConfiguration.java](common/common-monitor/src/main/java/com/libo/inventory/common/monitor/ActuatorSecurityAutoConfiguration.java) | 只在独立管理端口匿名放行 `GET /actuator/prometheus`，保留业务端口原有权限 |
| [ActuatorSecurityTest.java](common/common-monitor/src/test/java/com/libo/inventory/common/monitor/ActuatorSecurityTest.java) | 验证匿名读取、JVM 指标格式、application 标签和业务端口保护 |

### 为什么修改 common 后五个服务都要重新构建？

每个可执行 JAR 的 `BOOT-INF/lib` 都包含自己的 common-monitor 和依赖副本。更新源码或本地 Maven 仓库不会修改已构建的 JAR、镜像或正在运行的 Pod。

首次普通打包虽然返回成功，但检查发现五个 JAR 都缺少 Registry。现象与增量构建复用旧产物一致。强制重建后，逐个检查确认所有服务都包含 Registry 和新版公共配置。后续修改公共依赖时可以按本次成功路径复查。

~~~powershell
# 在项目根目录运行。Auth 独立构建，先更新本地仓库里的公共模块。
mvn -pl common/common-monitor install
mvn -DskipTests "-Dmaven.jar.forceCreation=true" package
mvn -f auth-service/pom.xml -DskipTests "-Dmaven.jar.forceCreation=true" package

# 每个可执行 JAR 都应列出 common-monitor 和 micrometer-registry-prometheus
Get-ChildItem *-service/target/*.jar | ForEach-Object {
    $_.Name
    jar tf $_.FullName | Select-String 'BOOT-INF/lib/(common-monitor|micrometer-registry-prometheus)-'
}
~~~

本次随后构建五个镜像，导入 Docker Desktop 节点的 containerd，按 Auth、Inventory、Submission、Approval、Aggregation 的顺序滚动重启。每个新 Pod 的存活、就绪、Prometheus 端点通过检查后再继续。沿用 `dev-1` 标签时，单独导入镜像不会替换已有 Pod。镜像导入细节见 [K8s 部署记录](KUBERNETES_API_GATEWAY.md)。

以后只调整 PodMonitor 的采集周期、PromQL 或 Grafana 面板，无需重建业务镜像。

## 3. Prometheus 部署在哪里？为什么又用 Helm？

沿用安装 Envoy Gateway 时的 Helm 3.20.2。这次新增了 prometheus-community Chart 仓库，并在同一集群创建独立的 `monitoring` Release 和命名空间。原有 Envoy Gateway 保持不变。

| 项目 | 本次配置 |
|---|---|
| 集群 | docker-desktop，单节点，4 核 CPU，约 7.76 GiB 内存 |
| Chart | kube-prometheus-stack 96.3.0 |
| Operator | v0.95.2，负责将 Prometheus 和 PodMonitor 等资源转换成运行配置 |
| Prometheus Server | v3.17.0，单副本，负责采集、存储和查询 |
| 资源请求 | Operator 为 50m CPU、128 MiB 内存，Prometheus 为 200m CPU、512 MiB 内存 |
| 访问方式 | ClusterIP，集群内使用 9090，未增加 Gateway 路由 |
| 暂未启用 | Grafana、Alertmanager、Node Exporter、kube-state-metrics、默认规则和 Kubernetes 组件采集 |

### 为什么申请 5 GiB？

Prometheus 需要跨 Pod 重建保留历史样本。使用默认的 `standard` 本地存储类，申请 5 GiB、ReadWriteOnce 的持久卷。该容量是存储申请量，和内存请求分开计算。实际测量时，初始化前目录占用约 4 KiB，刚开始采集时约 84 KiB。这两个瞬时读数无法预测七天后的容量。

配置同时使用 7 天保留期和 4 GB 大小阈值，先达到的条件会触发相应清理。预留空间供写入日志和活跃数据使用，4 GB 并非整个目录的硬上限。单节点本地卷仍依赖该节点，不能据此保证集群删除后可恢复。

## 4. 如何复现监控基础设施？

以下 PowerShell 命令针对已部署五个新版微服务的 Docker Desktop 环境。当前集群已执行完成。Helm 命令使用 PATH 中的 helm，若未加入 PATH，可用本机安装路径调用。

~~~powershell
kubectl --context docker-desktop apply -f k8s/monitoring/namespace.yaml
helm repo add prometheus-community https://prometheus-community.github.io/helm-charts
helm upgrade --install monitoring prometheus-community/kube-prometheus-stack `
  --kube-context docker-desktop --namespace monitoring --version 96.3.0 `
  -f k8s/monitoring/prometheus-values.yaml --wait --timeout 5m
kubectl --context docker-desktop -n monitoring get pods,pvc,svc
kubectl --context docker-desktop apply -f k8s/monitoring/pod-monitor.yaml
# 先核对五个目标均为 UP，再应用策略并复查
kubectl --context docker-desktop apply -f k8s/monitoring/network-policy.yaml
~~~

[namespace.yaml](k8s/monitoring/namespace.yaml) 负责创建命名空间。[prometheus-values.yaml](k8s/monitoring/prometheus-values.yaml) 管理 Helm 安装参数。Operator 还需要集群级 CRD 和权限。PodMonitor 与 NetworkPolicy 使用独立 YAML 管理。

### 为什么 Helm 已经显示 deployed，Pod 还没有就绪？

这次 Operator 已就绪、PVC 已绑定时，由 Operator 创建的 Prometheus Pod 仍在下载镜像。首次 `kubectl wait` 等待 180 秒超时。检查 Pod 事件和节点镜像层后发现下载仍在推进，因此延长等待，没有重装。约 119 MB 的 Prometheus 镜像首次拉取耗时 4 分 47 秒。

最终 Operator 为 1/1 Running，Prometheus 为 2/2 Running，重启次数均为 0。Prometheus 的 2/2 表示一个 Pod 内两个容器就绪。通过 PromQL 验证 Prometheus 和 Operator 自身均为 UP。

## 5. PodMonitor 怎样适配多个副本和 HPA？

[PodMonitor](k8s/monitoring/pod-monitor.yaml) 分两层选择目标。

1. Prometheus 在集群中查找带有 `release: monitoring` 标签的 PodMonitor。当前资源位于 monitoring 命名空间，名为 inventory-services。
2. 该 PodMonitor 只选择 inventory 命名空间中 `app` 属于五个指定服务的 Pod。每个 Pod 通过命名端口 `management` 暴露 9090，采集路径为 `/actuator/prometheus`，间隔 15 秒，超时 10 秒。

`jobLabel: app` 使 Prometheus 使用 Pod 的 app 标签作为 job。服务增加副本或 Pod IP 改变时，符合条件的实例会自动发现。此次只验证了当前五个实例，没有执行 HPA 扩缩容实验。以后新增第六个服务，需要同步更新 PodMonitor 和 NetworkPolicy 的服务列表。

## 6. 不使用 OAuth2，怎样限制监控访问？

[NetworkPolicy](k8s/monitoring/network-policy.yaml) 名为 inventory-management-ingress，虽然文件放在 monitoring 目录，资源实际创建在目标 Pod 所在的 inventory 命名空间。策略仅限制入站流量。

| 目标命名端口 | 允许来源 | 实际验证 |
|---|---|---|
| management，9090 | 同时匹配 monitoring 命名空间和指定 Prometheus 实例标签的 Pod | 五个目标持续 UP，普通业务 Pod 跨 Pod 连接均失败 |
| http，8081 至 8085 各自的业务端口 | 保留原有来源范围和应用层认证 | 五个服务的 TCP 连接全部成功，Auth 的 OIDC 接口可访问 |
| kafka-https，8445 | 保留原有来源范围 | Auth 的 TLS 端口可建立 TCP 连接 |

策略中的 namespaceSelector 和 podSelector 写在同一来源条目中，要求同时满足。仅仅部署在 monitoring 命名空间不会自动获得权限。此策略覆盖匹配 Pod 的入站流量，新增其他监听端口时要复查放行规则。

**如何确认网络插件真的执行了策略？** 同一 Approval Pod 在应用策略前能访问 Auth 的 9090 健康端点，应用后请求超时，8085 上的 OIDC 接口仍能正常读取。再从其他业务 Pod 检查五个服务的端口，核对最新采集样本和 Pod 就绪状态。当前 Docker Desktop 的 kindnet 环境通过了这些检查，无需另装网络插件。

该结果针对本地集群的跨 Pod 流量。kubelet 探针继续工作。此策略不覆盖同 Pod 内访问、具备权限的端口转发，也没有单独限制 Prometheus Server 查询接口的访问来源。

## 7. 验证结果与 Grafana 交接

以下是应用 NetworkPolicy 后的查询结果。job 来自 Pod 标签，application 来自 Spring 的应用名，创建 Grafana 变量时要区分两者。

| job | application | up | JVM 内存指标 |
|---|---|---:|---|
| auth-service | auth-service | 1 | 有 |
| inventory-service | inventory-service | 1 | 有 |
| submission-service | adjustment-submission-service | 1 | 有 |
| approval-service | adjustment-approval-service | 1 | 有 |
| aggregation-service | adjustment-aggregation-service | 1 | 有 |

五个 Pod 均就绪，重启次数为 0。策略生效后复查时各目标最新样本年龄均在约 4 秒以内。接入时 `approval_approved_total` 返回 0，说明指标存在，本次未创建审批请求验证增量。

### 需要再单独测试 Prometheus Web UI 吗？

阶段决定是保留已完成的 PromQL 验证，将其余业务图表查询放到 Grafana 阶段。临时排查时可在本机执行以下命令，再打开 [Prometheus 查询页](http://localhost:19090/query)，结束后按 Ctrl+C。

~~~powershell
kubectl --context docker-desktop -n monitoring port-forward service/monitoring-kube-prometheus-prometheus 19090:9090
~~~

| 检查内容 | PromQL |
|---|---|
| 每个目标能否采集 | `up{namespace="inventory"}` |
| 检查最新样本年龄，单位秒 | `time() - timestamp(up{namespace="inventory"})` |
| 各服务的 JVM 内存序列数 | `count by (job, application) (jvm_memory_used_bytes{namespace="inventory"})` |
| 审批通过累计次数 | `approval_approved_total{namespace="inventory"}` |
| 后续面板示例，估算过去一小时审批通过次数 | `sum(increase(approval_approved_total{namespace="inventory"}[1h]))` |

若某个服务完全没有出现在 up 查询结果中，先核对 PodMonitor 的 release 标签、Pod 的 app 标签和命名端口。若目标存在但 up 为 0，再看 Targets 的错误信息，检查端点、超时和 NetworkPolicy。

**下一阶段**　在同一集群部署 Grafana，数据源使用集群内地址 `http://monitoring-kube-prometheus-prometheus.monitoring.svc.cluster.local:9090`。在 Dashboard 中验证 CPU、HTTP 请求量与耗时、数据库连接池、Kafka 客户端和审批计数。暂不重复部署 Prometheus。消费组已提交 Offset 的积压监控留给后续 Kafka Exporter，告警、日志和链路追踪分别推进。
