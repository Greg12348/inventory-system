# Actuator 与 Micrometer 阶段总结

**后续进展**　Prometheus 采集和 NetworkPolicy 已部署并验证。本文保留 Actuator 阶段当时的状态，最新配置见 [Prometheus 阶段总结](PROMETHEUS.md)。

**2026-12-16 · Docker Desktop Kubernetes · inventory 命名空间**

五个微服务已完成滚动部署。每个 Pod 在独立的 9090 端口提供健康检查和运行指标。部署后五个 Pod 的存活、就绪检查均返回 UP，检查时重启次数均为 0。唯一的自定义业务指标是审批通过次数 `approval.approved`。

**当前边界**　可以查看单个实例的当前指标，尚未集中采集、保存历史或配置告警。监控端点允许匿名读取，集群内的访问来源尚未通过 NetworkPolicy 限制。本文更新了[上一阶段部署记录](KUBERNETES_API_GATEWAY.md)中的健康检查方式。

## 1. Actuator 和 Micrometer 分别做什么？

以审批通过为例，业务代码调用 Micrometer 的 Counter 记录一次成功，Actuator 通过 HTTP 端点把当前计数提供给查询者。Spring Boot 负责自动配置。引入 Actuator Starter 后，项目已具备 Micrometer 核心指标能力，无须再做一轮基础接入。

~~~text
应用运行数据、审批通过事件
         ↓
Micrometer MeterRegistry → Actuator /actuator/metrics/{name} → 单实例查询

Spring Boot 应用可用性状态 → Actuator /actuator/health/... ← kubelet 定期检查
~~~

健康探针不依赖 Prometheus 或 Grafana。后续 Prometheus 会定期从每个实例拉取专用格式的指标，Grafana 再查询 Prometheus。

### 为什么没有逐个注册 Controller，也能看到 HTTP 指标？

Spring Boot 根据依赖、Bean 和配置启用对应的观测组件。HTTP 请求经过框架处理时可以记录耗时、方法、路由模板和状态码，无须主动调用每个业务接口。某些指标要等第一次请求或客户端创建后才出现。

| 观察对象 | 数据来源及含义 |
|---|---|
| JVM、CPU、磁盘 | JVM 和系统管理接口提供内存、GC、线程、CPU 与空间数据 |
| HTTP | 请求处理过程中的观测记录，例如 `http.server.requests` |
| 数据库 | DataSource 和连接池提供活跃连接、空闲连接等数据 |
| Kafka | 已绑定的 Producer、Consumer 客户端提供发送、拉取和延迟指标 |
| 应用 | Spring Boot 提供启动耗时、运行时间等信息 |

HTTP 200 可以表示批准或拒绝。框架无法从状态码判断实际审批决定，这也是保留一个业务指标的原因。

## 2. 哪些代码放在 common，哪些留在服务？

| 位置 | 职责 |
|---|---|
| [common-monitor/pom.xml](common/common-monitor/pom.xml) | 统一引入 Actuator 和 Spring Security |
| [actuator.properties](common/common-monitor/src/main/resources/inventory/actuator.properties) | 管理端口、端点范围、健康分组、服务信息和指标标签 |
| [ActuatorSecurityAutoConfiguration](common/common-monitor/src/main/java/com/libo/inventory/common/monitor/ActuatorSecurityAutoConfiguration.java) | 独立管理端口的安全过滤链 |
| [AutoConfiguration.imports](common/common-monitor/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports) | 让 Spring Boot 自动发现公共安全配置 |
| [ApprovalMetrics](adjustment-approval-service/src/main/java/com/libo/inventory/approval/monitor/ApprovalMetrics.java) | 定义审批通过次数和计数时机 |
| 各服务的 Deployment | 由 kubelet 执行启动、存活和就绪检查 |

五个服务都依赖 `com.libo:common-monitor:0.0.1-SNAPSHOT`。各服务在基础 `application.properties` 的 `spring.config.import` 中引入 `classpath:inventory/actuator.properties`，保留原有 Kafka 和环境配置。Auth 的开发环境导入仍留在 `application-dev.properties`。

公共配置使用 `spring.application.name` 填充 `info.app.name` 和指标标签 `application`。每个 Pod 有自己的 IP，可以共用 9090。在同一台主机上直接运行多个 JVM 时，可分别设置 `MANAGEMENT_SERVER_PORT`。若在 K8s 修改端口，还要同步更新 Deployment 中名为 `management` 的容器端口。

## 3. 为什么监控不使用 OAuth2？

最初考虑只放行健康检查，对 info 和 metrics 要求 JWT。最终决定让 kubelet 和后续的 Prometheus 直接读取管理端口，省去监控采集方申请、刷新 Token 的依赖。业务 API 继续使用原来的认证规则。

公共安全链按实际接收请求的本地端口匹配，只有管理端口与业务端口不同才启用匿名放行。允许的请求如下。

| GET 路径 | 返回内容 |
|---|---|
| `/actuator/health` | 整体健康状态，隐藏详细信息和组件列表 |
| `/actuator/health/liveness` | Spring Boot 存活状态 |
| `/actuator/health/readiness` | Spring Boot 就绪状态 |
| `/actuator/info` | 应用名称 |
| `/actuator/metrics` | 当前可查询指标名 |
| `/actuator/metrics/{name}` | 单项指标及其测量值 |

关闭端点发现页，管理端口上的其他路径和方法默认拒绝。没有为 9090 新增对外 Service 或 Gateway 路由。

**为什么 Grafana 登录以后还要考虑访问控制？** 能直连 Pod IP 的调用方可以绕过 Grafana。独立端口方便限制流量来源，本身不提供网络隔离。后续需确认网络插件支持并执行 NetworkPolicy，允许采集方及探针正常访问，并验证其他来源无法读取指标。当前不能假定只有监控团队能访问。

## 4. 审批通过次数如何保证计数时机正确？

[ApprovalRecordRepository.finish](adjustment-approval-service/src/main/java/com/libo/inventory/approval/repository/ApprovalRecordRepository.java) 是正常审批和对账恢复共用的完成入口。

1. 校验任务版本、状态和执行权。重复完成同一任务时，更新失败并返回，不发布计数事件。
2. 只有处理结果为 `SUCCESS` 且决定为 `APPROVED` 时，才保存 Kafka Outbox 记录并发布本地 `ApprovalCompleted` 事件。
3. `ApprovalMetrics` 用 `@TransactionalEventListener(AFTER_COMMIT)` 在事务提交后执行 `approved.increment()`。

| 情形 | 计数变化 |
|---|---|
| 首次成功提交审批通过决定 | +1 |
| 审批拒绝、事务回滚、重复完成 | 0 |
| 对账首次确认审批通过并提交 | +1 |
| Kafka 重发同一条 Outbox 消息 | 0 |

该指标衡量本实例观察到的审批通过次数。它不能证明 Kafka 已发送成功或 Aggregation 已入库。计数保存在内存中，实例重启会重置，进程在提交后、计数前退出也可能漏记。审计和历史总量应查询业务记录。

自定义指标由开发团队直接实现。当前约定其余业务使用默认指标，未增加审批耗时、Outbox 积压、重试或 DLQ 等自定义指标。采集权限、共享平台和生产告警可与监控团队协作处理。

## 5. K8s 如何使用这些端点？

之前 Auth 通过 OIDC 接口检查就绪，其他四个服务只检查 TCP 端口。现在五份 Deployment 都在应用容器下配置三种 HTTP 探针。kubelet 直接访问 Pod IP 的 `management` 端口，不经过 API Gateway。Approval 和 Aggregation 的 Kafka 代理容器保持原配置。

| 探针 | /actuator/health 下的路径 | 周期 | 连续失败阈值 | 达到阈值后的行为 |
|---|---|---:|---:|---|
| Startup | liveness | 5 秒 | 36 | 重启应用容器 |
| Liveness | liveness | 10 秒 | 3 | 重启应用容器 |
| Readiness | readiness | 5 秒 | 3 | 标记未就绪，普通 Service 暂停向该 Pod 分发流量 |

每次请求超时为 3 秒。Startup 给应用约 180 秒的启动窗口，首次成功后才开始另外两项检查。Readiness 恢复后 Pod 可重新接收流量。

**探针能判断什么？**

- 两个探针组只包含 `livenessState` 和 `readinessState`。整体 health 可能因数据库异常报告 DOWN，同时两个探针仍为 UP。共享依赖故障不会直接触发所有应用重启。
- Readiness 失败不会自动暂停 Kafka Consumer。Aggregation 能否持续消费还需结合消费进度判断。
- 管理端口健康不能证明业务端口可用。Auth 的新探针也不再直接验证 OIDC 接口。若要验证实际业务能力，可追加业务端口检查或独立的端到端监测。

## 6. 部署中遇到了哪些问题？

| 现象 | 处理 |
|---|---|
| 根工程能编译，独立服务可能解析不到本地 common 依赖 | 根项目统一注册公共模块。Auth 仍独立构建，先安装 common-monitor 到本地 Maven 仓库 |
| 公共安全配置编译时找不到 HttpServletRequest | 将 Web MVC 从仅测试依赖改为可选编译依赖，服务各自保留 Web MVC |
| Aggregation 没有自定义业务安全链 | 公共自动配置排在 Spring Boot 默认安全配置之后，分别测试自定义链和默认链 |
| 本机没有 Python 或 Node 的 YAML 解析包 | 用 Maven 缓存中的 SnakeYAML 校验五份清单的端口、探针和参数 |
| Docker Desktop 使用独立节点镜像存储 | 构建五个服务镜像后导入 desktop-control-plane 的 containerd，再更新 Deployment |
| kubectl diff 找不到外部 diff | 将 Git 自带的 diff.exe 所在目录加入当前进程 PATH，再检查差异 |
| 更新过程中暂停，不能确认是否已生效 | 恢复前检查 Deployment 和 Pod，确认仍为旧配置，再逐个滚动更新并等待就绪 |

本次按 Auth、Inventory、Submission、Approval、Aggregation 的顺序更新。探针变更修改了 Pod 模板，触发滚动部署。若以后仅覆盖相同的 `dev-1` 镜像标签，重新 apply 未变化的 YAML 不会自动替换现有 Pod。镜像导入和更新步骤见[本地部署记录](KUBERNETES_API_GATEWAY.md)。

## 7. 验证结果和复查方法

[监控安全测试](common/common-monitor/src/test/java/com/libo/inventory/common/monitor/ActuatorSecurityTest.java) 2 项通过，[审批完成测试](adjustment-approval-service/src/test/java/com/libo/inventory/approval/kafka/outbox/ApprovalCompletionTest.java) 6 项通过。五个 JAR 均包含公共模块和配置导入。以下为部署当时的实际读数，指标种类会随实例活动变化。

| Deployment 清单 | 业务 HTTP 端口 | Pod 就绪容器 | Liveness / Readiness | 指标名数量 |
|---|---:|---:|---|---:|
| [Auth](k8s/auth.yaml) | 8085 | 1/1 | UP / UP | 118 |
| [Inventory](k8s/inventory.yaml) | 8084 | 1/1 | UP / UP | 92 |
| [Submission](k8s/submission.yaml) | 8081 | 1/1 | UP / UP | 92 |
| [Approval](k8s/approval.yaml) | 8082 | 2/2 | UP / UP | 94 |
| [Aggregation](k8s/aggregation.yaml) | 8083 | 2/2 | UP / UP | 172 |

五个 info 端点均返回对应应用名称。新 Approval Pod 的 `approval.approved` 为 0。本次没有在集群创建新审批验证增量，也没有做故障注入、压力测试或验证滚动更新期间的业务连续性。

在 PowerShell 中可用下面的命令临时转发 Approval 的监控端口。使用本机 19090 避免与其他程序冲突。

~~~powershell
kubectl --context docker-desktop -n inventory get pods
kubectl --context docker-desktop -n inventory port-forward deployment/approval-service 19090:9090
~~~

保留转发窗口，在另一个 PowerShell 窗口查询。结束时在转发窗口按 Ctrl+C。

~~~powershell
$base = 'http://127.0.0.1:19090/actuator'
Invoke-RestMethod "$base/health/liveness"
Invoke-RestMethod "$base/health/readiness"
Invoke-RestMethod "$base/info"
(Invoke-RestMethod "$base/metrics").names
(Invoke-RestMethod "$base/metrics/approval.approved").measurements
~~~

## 8. 后续监控计划

1. **Prometheus**。在 common-monitor 加入 Prometheus Registry，同时修改端点暴露列表和安全链，放行专用采集路径。计划在同一集群的 monitoring 命名空间部署采集组件，配合网络隔离。当前尚未开放 `/actuator/prometheus`。
2. **多副本与 Grafana**。按 Pod 自动发现采集目标，适配 HPA。按实例计算 Counter 的区间增量后再汇总，处理重启和扩缩容。Grafana 用于查询与展示。
3. **链路、日志和告警**。后续分别讨论 OpenTelemetry 与 Jaeger、Loki、Alertmanager。
4. **最后处理 Kafka Exporter**。先确认平台团队是否已提供消费组积压数据。客户端 lag 依据当前消费位置计算，消费组 lag 使用已提交的 Offset。假设单个分区日志末端为 1000，客户端位置为 900，已提交位置为 800，两种差值分别是 100 和 200。消费者停机后，应用端无法继续提供实时数据。计划以独立采集的消费组 lag 作为积压告警的主要依据，客户端指标用于辅助排查。
