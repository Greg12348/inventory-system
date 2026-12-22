# Kubernetes 与 API Gateway 部署及问题记录

**2026-12-16 更新**　第 1～6 节保留首次部署过程。第 7～8 节汇总当前状态和传输安全决策，第 9～12 节记录 Redis 全局限流、网关待办、扩缩容与多环境隔离。

**2026-12-15 本地开发环境阶段总结**　五个微服务均已在 Docker Desktop Kubernetes 上运行。通过 Envoy 登录、提交申请、经理批准、Kafka 发布和 Aggregation 入库的正常流程已验证一次。下文记录当时的部署状态，便于后续排查和继续开发。

**两个容易误判的地方**　443 目前只供 Kafka Broker 获取公钥。用户登录和业务请求仍走 HTTP。Aggregation 已消费入库，夜间汇总与汇总消息发布都未启用。

## 1. 哪些组件部署在哪里？

~~~text
Windows 客户端
  ├─ localhost:8085  → Envoy → Auth
  └─ localhost:80    → Envoy → Submission 或 Approval

Docker Desktop Kubernetes
  envoy-gateway-system
    Envoy Gateway Controller  管理网关配置
    Envoy Proxy               接收和转发请求
    envoy-ratelimit           使用 Compose Redis 共享库存查询计数
  monitoring
    Prometheus、Grafana、Jaeger、Alertmanager
  inventory
    Approval ──委托审批──→ Submission ──主动查库存──→ Inventory
       │                        │
       └────────换取 Token──────┴────→ Auth
    Approval + HAProxy ──→ Kafka ──→ HAProxy + Aggregation
                            │
                            └─ HTTPS 443 → Envoy → Auth 公钥

Docker Compose
  Kafka 单 Broker、五个服务各自的 MySQL、原有数据卷
  Redis 单实例（临时计数，无持久化）
~~~

图中的 Kafka 位于集群外。库存查询由员工主动发起，提交与审批不会自动查询 Inventory。所有业务 Deployment 都是单副本。

| 服务与配置 | 集群内地址 | Compose MySQL 主机端口 | 本次部署情况 |
| --- | --- | --- | --- |
| [Auth](k8s/auth.yaml) | auth-service:8085、8445 | 3308 | 1/1，dev 模式，复用开发签名密钥，8085 提供 OAuth2，8445 提供 HTTPS |
| [Submission](k8s/submission.yaml) | submission-service:8081 | 3307 | 1/1，通过内部 DNS 调用 Auth 和 Inventory，关闭测试数据清理 |
| [Approval](k8s/approval.yaml) | approval-service:8082 | 3309 | 2/2，业务容器和 HAProxy，批准事件 Outbox 已打开 |
| [Aggregation](k8s/aggregation.yaml) | aggregation-service:8083 | 3310 | 2/2，业务容器和 HAProxy，消费并发数 3 |
| [Inventory](k8s/inventory.yaml) | inventory-service:8084 | 3306 | 1/1，仅集群内部访问 |

**为什么有些 Pod 显示 2/2？** 两个容器都已就绪，仍只有一个 Pod。Aggregation 的三个 Kafka Consumer 也在同一业务容器内。当前尚未验证多 Pod 之间的负载分配。

**为什么 MySQL 和 Kafka 没一起迁入 Kubernetes？** 两者已有独立的 [Compose 配置](compose.yaml) 和持久化数据。迁移应用时继续使用原实例，避免同时迁移数据、证书和消费进度。Pod 用 `host.docker.internal` 连接 Windows 映射的 MySQL 端口。Kafka 还会向客户端返回 Broker 地址，需要额外处理，见第 4 节。

## 2. Kubernetes 和网关分别负责什么？

| 资源 | 本项目中的作用 |
| --- | --- |
| [Namespace](k8s/namespace.yaml) | 将应用放在 inventory，控制器及代理放在 envoy-gateway-system |
| Deployment、ClusterIP Service | 维护 Pod，通过固定的集群 DNS 名称访问后端。Pod IP 可变 |
| ConfigMap、Secret | 分离地址、功能开关与密码、客户端密钥、签名文件、信任库 |
| Readiness Probe | Auth 检查 OIDC 发现接口，其他服务检查 TCP 端口。端口就绪不能证明数据库和消息链路都正常 |
| [GatewayClass](k8s/gateway-class.yaml) | inventory-envoy 指定由 Envoy Gateway Controller 处理 |
| [Gateway](k8s/gateway.yaml) | inventory-gateway 定义监听端口、协议、TLS 证书和可挂载的路由范围，仅允许同命名空间的 HTTPRoute |
| HTTPRoute、SecurityPolicy | 根据主机、方法和路径选择后端，对两条业务路由分别配置 JWT 策略 |

本地版本为 Kubernetes v1.36.1、Gateway API v1.6.1、Envoy Gateway v1.10.1。通过 Helm 安装控制器，Release 名为 `eg`。只安装 Gateway API 的资源定义还不能转发请求，需要控制器生成并管理 Envoy Proxy。

**API Gateway 和 LoadBalancer 为什么可以同时存在？** Envoy 使用 Kubernetes LoadBalancer Service 把入口端口映射到主机。请求到达代理后，Envoy 再执行 TLS、路由和 JWT 策略。后端微服务保留 ClusterIP，无需给每个服务单独建立外部入口。

## 3. 哪些路径开放？为什么还保留服务内的 OAuth2？

| 入口 | 路由与目标 | 已配置的范围 |
| --- | --- | --- |
| HTTP 8085，localhost | [auth-route](k8s/auth-route.yaml) → Auth 8085 | 登录、注销、授权码、换取 Token、JWKS、OIDC 和 OAuth2 元数据，共七条精确路径 |
| HTTP 80 | [submission-route](k8s/submission-route.yaml) → Submission 8081 | 提交、历史和详情、撤销、通知、库存查询，要求 audience 为 submission-service |
| HTTP 80 | [approval-route](k8s/approval-route.yaml) → Approval 8082 | 待审批列表、操作查询和恢复、批准、拒绝，要求 audience 为 approval-service |
| HTTPS 443，host.docker.internal | [kafka-jwks](k8s/kafka-jwks-route.yaml) → Auth 8085 | 仅 GET /oauth2/jwks，使用 gateway-jwks-tls |

业务路由按方法和路径列出允许的操作。内部对账、Submission 的审批写接口、管理员作废、测试数据清理、Inventory 和 Aggregation 均未通过这些路由直接开放。JWKS 返回公开验签密钥，不能要求调用方先持有 JWT。主机名匹配也不能限定调用者一定是 Kafka。

**为什么 Gateway 验证配置只有几行？** Auth 负责用户登录、授权码与 PKCE、签发令牌和 Token Exchange。Envoy 的 SecurityPolicy 使用 Auth 的 JWKS 验签并检查令牌有效期、issuer 和目标 audience。服务之间可以通过内部 DNS 直接调用，业务服务继续使用 common-security 校验身份、角色、scope、门店及委托权限。

- JWT 的 `iss` 保持 `http://localhost:8085`，网关、后端和 Broker 对签发者的判断保持一致。
- Pod 通过 `http://auth-service:8085/oauth2/token` 换取令牌。Envoy 通过 `http://auth-service.inventory.svc.cluster.local:8085/oauth2/jwks` 取公钥。签发者标识与内部访问地址承担不同作用。
- Gateway 使用 YAML 声明策略，不加载 Java common 模块。服务端保留 [熔断与重试](CIRCUIT_BREAKER.md)、[员工限流和重试预算](RATE_LIMITER.md)、幂等和 Outbox。网关重复重试整个请求可能再次执行 Token Exchange 或业务操作，因此本次未增加入口重试。

## 4. Kafka 为什么要处理两个方向的网络问题？

### Pod 怎样访问 Compose 中的 Kafka？

普通 MySQL 客户端可以直接使用映射端口。Kafka 客户端连接引导地址后，还会按 Broker 返回的 `advertised.listeners` 建立连接。当前 Broker 公布 `127.0.0.1:9092`。在 Pod 内，这个地址指向 Pod 自己。只改 bootstrap 地址仍然会遇到问题。

选择给 Approval 和 Aggregation 各增加一个 HAProxy 原生 Sidecar。它们复用 [kafka-relay.yaml](k8s/kafka-relay.yaml)，在 Pod 的回环地址监听。TCP 透传保留了 Java 客户端的 TLS 校验。

| 连接发起方 | Pod 内访问地址 | HAProxy 转发目标 |
| --- | --- | --- |
| Kafka Producer / Consumer | 127.0.0.1:9092 | host.docker.internal:9092，Compose Kafka |
| Kafka OAuth2 客户端 | https://localhost:8445/oauth2/token | auth-service.inventory.svc.cluster.local:8445，Auth HTTPS |

另一种做法是给 Broker 配置 Pod 可达的广播地址并同步调整证书。此次优先保留本地客户端和证书兼容性，代价是每个相关 Pod 多一个转发容器。

### Kafka Broker 怎样访问迁入集群的 Auth？

原来 Windows 上的 Auth 直接监听 8445。停止本地 Java 进程后，Broker 原先的 `host.docker.internal:8445` 入口消失。Pod 内的 Sidecar 只解决客户端出站连接，无法替集群外的 Broker 获取公钥。

讨论过临时 port-forward、单独的 LoadBalancer、TLS Passthrough 和 TLS Termination。临时转发依赖本机进程，TLS Passthrough 无法按 HTTP 路径限制请求。最终复用 Envoy，在 443 终止 TLS，按主机、方法和路径转发公钥请求。

~~~text
Kafka Broker → https://host.docker.internal:443/oauth2/jwks
             → Envoy 终止 TLS，匹配 GET 路径
             → http://auth-service:8085/oauth2/jwks
~~~

Broker 校验网关证书和主机名。开发环境复用现有 Auth 证书和私钥，证书包含 host.docker.internal，Broker 已信任其 CA。生产环境应按实际域名独立管理网关私钥和证书。此处的 443 不承担业务登录或业务 API 的 HTTPS。

**重建 Kafka 时最容易遗漏的配置**　[端口覆盖文件](k8s/kafka-gateway.env) 设置 `AUTH_KAFKA_PORT=443`，同时影响 JWKS URL 和 JVM 的 OAuth URL 白名单。单独使用默认 Compose 配置重建可能回到 8445。下列命令会短暂中断单 Broker，仅在需要时执行。

~~~powershell
docker --context desktop-linux compose --env-file .env --env-file k8s/kafka-gateway.env up -d --no-deps kafka
~~~

切换前先验证 TLS 和 JWKS，操作顺序及回退说明见 [Kafka JWKS 入口记录](k8s/kafka-jwks.md)。

## 5. 部署中遇到了哪些问题？如何处理？

### 5.1 集群、构建和 Pod 启动

| 现象 | 原因及处理 | 如何确认 |
| --- | --- | --- |
| docker-desktop 连接被拒绝，默认上下文还是 AWS EKS | Docker Desktop 内置 Kubernetes 当时处于 Disabled。最初额外创建了独立 kind，随后按决定清理独立集群、工具、镜像和空网络，启用 Docker Desktop 内置 kind 单节点 | 明确指定 docker-desktop，节点 desktop-control-plane 为 Ready，系统 Pod 正常，未修改 EKS |
| Auth 执行 Maven clean 时无法删除 JAR | Windows 本地 Java 进程占用 JAR 和 8085、8445。核对进程后停止本项目运行中的 Auth 和 Aggregation，保留 IDE、数据库和 Kafka | 端口释放，重新打包成功 |
| Docker 已有镜像，Auth Pod 却报 ErrImageNeverPull | 本机 Docker 镜像未出现在节点 containerd 的 k8s.io 命名空间。清单设置 imagePullPolicy 为 Never，节点不会自行拉取 | 使用 docker save 将镜像流导入 desktop-control-plane 的 containerd，按完整镜像名和标签核对后 Pod 就绪 |
| 修改 ConfigMap 后需要让进程读取新开关 | 本项目通过环境变量注入开关。更新配置后分别滚动重启 Aggregation 和 Approval | 核对运行中 Pod 的开关、消费组成员和数据库扫描计数 |

Auth 使用独立的 [Dockerfile](auth-service/Dockerfile) 和 Maven 工程。根目录 reactor 负责四个业务服务及 common 模块。[公共 Dockerfile](k8s/Dockerfile) 和 [build-local.ps1](k8s/build-local.ps1) 负责四个业务镜像和 HAProxy 的本地导入，**脚本不包含 Auth**。脚本依赖 Windows、Docker Desktop 单节点名称及 linux/amd64。重建集群后需要重新确认节点镜像和 Secret。

### 5.2 为什么 Gateway 显示正常，客户端仍然失败？

| 现象 | 排查和处理 |
| --- | --- |
| Windows 直接访问集群分配的 172.19.0.5 超时 | 使用 Docker Desktop 映射的 localhost 入口。该 IP 是当时的分配结果，不写死在客户端 |
| 最初访问 80 返回 404 | Envoy 日志显示 route_not_found，证明请求已到代理。当时尚未配置 HTTPRoute，创建路由后按实际路径验证 |
| Gateway 显示 Programmed，但 Windows 只有 80 在监听 | 集群 Service 已列出 443 和 8085，后端端点存在，Docker Desktop 仍保留旧主机映射。核对资源归属后，仅删除由 Envoy 管理的本地 LoadBalancer Service，让控制器重新创建。三个端口随后均可访问 |
| approval-route 的 Accepted 为 True，ResolvedRefs 却为 False | 路由先于后端部署，报 BackendNotFound。创建 approval-service 后两个条件均为 True |
| 无 Token 时返回 401 | 说明请求在身份校验阶段已被拦截。即使后端 Service 缺失也可能返回 401，所以还要确认后端引用和有效 Token 的业务调用 |
| Kafka 容器内的公钥检查命令失败 | 容器没有 curl，BusyBox wget 不支持指定 CA 的参数，PowerShell 管道还引入过 BOM。改用容器内 OpenSSL，使用 truststore 导出的 CA 校验证书链和主机名，再发送 GET，返回 200 和 RSA 公钥 |

重建 LoadBalancer Service 是本地端口映射故障的一次性处理，会短暂中断入口。常规更新先检查监听、路由条件、Service、EndpointSlice、主机端口和代理日志，不把删除 Service 放进日常部署脚本。

### 5.3 首次部署为什么分阶段打开开关？

1. 先准备集群、命名空间、Envoy、镜像和 Secret。Auth、Inventory、Submission 分别部署并确认数据库连接。
2. 用 [InstallGatewayTls.java](k8s/InstallGatewayTls.java) 写入 gateway-jwks-tls。用 [Approval 入口脚本](k8s/install-approval-secret.ps1) 和 [Aggregation 入口脚本](k8s/install-aggregation-secret.ps1) 调用[公共脚本](k8s/install-kafka-client-secret.ps1)，分别创建 approval-dev 和 aggregation-dev。共享脚本逻辑，各服务使用独立凭据。私钥、密码和 Token 不进入清单或本文。
3. 部署网关监听、路由和 JWT 策略。先从 Docker 网络验证公钥，再仅重建 Kafka。保留 inventory_kafka_data 数据卷，原批准事件 Topic 和死信 Topic 均存在。Broker 启动时 Envoy 记录了 GET /oauth2/jwks 返回 200。
4. 部署 Approval、Aggregation 和 Sidecar，初次启动时关闭自动处理。分别读取 9092 和 8445 的服务端证书，确认对应 Kafka 和 Auth。此时尚未证明 OAuth2 收发成功。
5. 先启用 Consumer。当时消费组不存在，三个分区的末端位移都为 0。首次订阅后，三个消费者成功登录并各获得一个分区。
6. 再启用 Approval Outbox。当时表内没有待发记录。11 秒内查询次数从 1 增至 3，错误为 0，符合每 5 秒扫描一次的配置。最后用一笔真实开发申请验证发布和消费。

**当前仓库中的开关已是联调后的值。** 再次应用 YAML 时，已有的待发记录或未消费事件可能立即被处理。若要复现首次分阶段启动，部署前先将前两项设为 false，再按上面的顺序打开。

| 开关 | 当前值 | 含义 |
| --- | --- | --- |
| AGGREGATION_KAFKA_ENABLED | true | 订阅 inventory.adjustment.approved，消费组 adjustment-aggregation-service |
| APPROVAL_KAFKA_OUTBOX_ENABLED | true | 扫描并发布已批准事件 |
| AGGREGATION_BATCH_ENABLED | false | 不运行夜间批处理 |
| AGGREGATION_KAFKA_OUTBOX_ENABLED | false | 不发布汇总结果 |

## 6. 实际验证到哪一步？

本阶段只执行了一次正常业务链路。使用门店 1、商品 101、数量 1、类型 OTHER。测试数据保留在开发库，后续启用批处理前应注意这条记录也可能被纳入汇总。

| 环节 | 观察结果 |
| --- | --- |
| 员工 1001 和经理 2001 分别登录 | 两次授权码 + PKCE 换取 Token 均为 HTTP 200 |
| 员工通过 Gateway 提交 | HTTP 201，PENDING |
| 经理通过 Gateway 批准 | HTTP 200，Approval 为 COMPLETED，员工再次查询为 APPROVED |
| Approval Outbox | SENT，retry_count 为 0，未记录错误 |
| Aggregation | approved_adjustments 已有同一申请，eventId、人员、门店、商品和数量均匹配，batch_id 为空 |

可按以下两个标识关联核查。

- requestId 为 `b5c6799c-0645-431d-9dfb-f0b3ae3d7796`
- eventId 为 `93f71113-e487-403b-9414-35c3685c7e69`

本次验证止于 Aggregation 入库。未覆盖夜间汇总、汇总发布、主动查库存、故障恢复、压力测试和所有 JWT 拒绝场景。业务完成边界另见 [Saga Pattern 讨论记录](SAGA_PATTERN.md)。

### 日常只读检查

在 PowerShell 中显式指定本地上下文，避免误查其他集群。以下命令不输出 Secret 内容。

~~~powershell
kubectl --context docker-desktop get nodes
kubectl --context docker-desktop -n inventory get deploy,pods,svc
kubectl --context docker-desktop -n inventory get gateway,httproute,securitypolicy
kubectl --context docker-desktop -n inventory describe httproute approval-route
kubectl --context docker-desktop -n envoy-gateway-system get pods,svc
kubectl --context docker-desktop -n inventory get endpointslices
Get-NetTCPConnection -State Listen | Where-Object { $_.LocalPort -in 80,443,8085 }
~~~

## 7. 哪些工作暂缓？以后按什么顺序继续？

下表区分已完成和暂缓的事项。当前保留单节点、单开发环境，本轮未扩容或创建新的 Namespace。

| 顺序 | 方向 | 后续工作与验证目标 |
| --- | --- | --- |
| 1 | 外部 HTTPS 与内部 mTLS（暂缓） | 保留现有开发环境，原因及 TODO 见第 8 节 |
| 2 | Gateway 流量控制 | 库存查询全局限流已配置。IP 限流暂缓，后续评估请求超时、请求体大小限制和 CORS |
| 3 | 健康检查和 Monitor | 五个服务已配置 [三类探针](ACTUATOR.md)、指标和追踪。Gateway 专项指标、Pod 资源与重启监控待完善。[Kafka 积压告警](ALERTMANAGER.md) 已写规则，仍缺 Kafka Exporter 数据 |
| 4 | 资源和多副本 | 依据实测配置 CPU、内存 requests/limits，验证多副本负载分配、滚动升级和 PodDisruptionBudget。Auth 扩容前检查登录会话与授权状态共享 |
| 5 | HPA 和 Redis | 准备资源指标，压测扩缩容。网关已配置 Redis，后续评估员工限流和重试预算是否需要跨实例共享 |
| 6 | 隔离与交付 | 业务 NetworkPolicy、环境隔离列为 TODO。本轮跳过团队 RBAC 和业务 Helm 模板化，尚未展开 CI/CD |

**为什么没有直接把每个 Pod 的额度除以 3？** 假设总目标为每秒 100 次，给三个 Pod 分配 33、33、34 次。实际流量为 50、20、20 时，总计只有 90 次，第一个 Pod 仍会拒绝 17 次。扩缩容和滚动更新还会改变总额度。

库存查询已在 [Gateway 全局限流策略](k8s/rate-limit/inventory-query.yaml) 中配置每秒 100 次，由 Envoy 限流服务通过 Redis 共享计数。K8s 中的 Submission 已关闭本地 API 总限流，保留单实例员工限流（每人每分钟 30 次）和额外重试预算（每秒 20 次）。未验证真实请求的 Redis 计数。

- [ ] TODO：暂缓 IP 限流。门店员工可能共享公网 IP，统一限制容易误伤。后续优先评估登录和 Token 获取接口，先确认网关能可靠识别来源 IP，再根据门店并发量设定阈值。

## 8. 已有 OAuth2，为什么还要考虑 HTTPS 和 mTLS？

**当前决定**　两项均暂缓。本地业务 API 仍走 HTTP 80，登录和签发令牌仍走 HTTP 8085。现有 HTTPS 443 仅为 Kafka 提供 JWKS，不覆盖登录和业务请求。开发环境的明文入口不应直接用于生产。

OAuth2 控制令牌可以访问哪些资源。JWT 签名能帮助服务发现令牌被篡改，但不会加密请求。以库存查询为例，如果有人从明文请求中截获有效的 Bearer Token，就可能在令牌过期前使用已有权限。HTTPS 在正确验证服务端证书时提供服务端身份验证、传输加密和完整性保护。参见 [RFC 6750 第 5 节](https://www.rfc-editor.org/rfc/rfc6750#section-5)。

Gateway 终止 TLS 后，到后端的连接需要独立保护。mTLS 要求双方在 TLS 握手中验证对方证书。例如 Inventory 可以验证调用方的工作负载身份，再按策略允许 Submission 访问。OAuth2 仍负责员工、门店和操作权限校验。参见 [TLS 1.3 身份验证](https://www.rfc-editor.org/rfc/rfc8446#section-4.4)。

- [ ] TODO：外部 HTTPS。统一 Gateway 域名、证书和信任链，覆盖登录、令牌及业务 API。同步 Auth issuer、资源服务、Gateway JWT、Kafka 预期 issuer 和客户端地址。验证 OAuth2 跳转、验签及 Kafka 连接后关闭明文入口。
- [ ] TODO：内部 mTLS。评估通过 Service Mesh 保护 Gateway 到服务及服务间通信，规划证书签发、轮换和调用方授权。先验证 Submission 到 Inventory 的正常调用，以及无证书或身份未获授权时的拒绝行为。

## 9. 库存查询的全局限流如何工作？

~~~text
GET /api/stores/{storeId}/products/{productId}/inventory
  → Envoy Proxy 匹配 submission-route 的 inventory-query 规则
  → envoy-ratelimit 访问 host.docker.internal:6379，使用 Redis 共享 API 额度
  → 放行后由 Submission 检查员工额度，再调用 Inventory
  → 需要重试时另行检查重试预算
~~~

**为什么用 Redis？** 如果有两个代理，各自允许 100 次/秒，本地计数合计可能放行 200 次。全局策略让代理共享同一个额度。网关看到的是到达限流环节的请求，即使后续被员工额度拒绝，也可能已经占用网关额度。网关看不到 Submission 内部发起的重试。

| 控制范围 | 配置 | 多副本时的边界 |
| --- | --- | --- |
| 库存查询 API | Envoy 全局 100 次/秒 | 仅覆盖匹配该路由规则的请求。绕过网关直连 Submission 不受此额度保护 |
| 员工 | Submission 每人 30 次/分钟 | 每个实例独立计数 |
| 下游重试 | Submission 额外 20 次/秒 | 每个实例独立计数，首次调用不扣重试预算 |

### 配置和部署顺序

1. [install-redis.ps1](install-redis.ps1) 创建并复用 Git 忽略的本地凭证文件。Redis 由 [Compose](compose.yaml) 管理，主机绑定 127.0.0.1:6379，容器上限 128 MiB，Redis maxmemory 为 64 MiB。关闭持久化，重启后计数清零。未来复用时可用 Key 前缀区分用途，但前缀不能隔离内存、淘汰策略或故障。
2. [凭证同步脚本](k8s/rate-limit/sync-redis-secret.ps1) 把密码写入 envoy-gateway-system 的 ratelimit-redis Secret。[Helm 配置](k8s/rate-limit/gateway-values.yaml) 让 envoy-ratelimit 通过 REDIS_AUTH 读取密码。轮换密码后需重新同步并重启读取该环境变量的限流服务。
3. [Submission 路由](k8s/submission-route.yaml) 为库存查询单独命名，沿用原有 JWT 策略。[BackendTrafficPolicy](k8s/rate-limit/inventory-query.yaml) 通过 sectionName 指向该规则，其他提交和通知接口不共用此额度。
4. [Submission 配置](k8s/submission.yaml) 设置 INVENTORY_API_LIMIT_AT_GATEWAY=true，关闭重复的本地 API 总限流。独立运行时默认 false。回退时先恢复本地限流并滚动更新，再撤掉网关策略。

**已验证**　Redis 认证、临时 Key 读写和递增、K8s 到 Redis 的网络连通性、策略 Accepted、限流服务就绪、Submission 滚动部署及三项限流单元测试。

**未验证**　按当时决定跳过真实流量验证。尚未用业务请求确认 Redis 扣额、超限返回 429、其他路由不扣额或多个代理共享额度。Redis 断连时的请求处理行为也未实测。

## 10. Gateway 还有哪些 TODO？

- [ ] **IP 限流**　见第 7 节。先识别可信代理和真实来源地址，考虑门店多人共用公网 IP 的情况。
- [ ] **请求超时**　Gateway 控制入口等待时间。在 common-http 统一服务间连接与读取超时，允许服务覆盖。库存查询的总预算应包含令牌交换、每次下游调用、重试间隔和处理余量。熔断器负责在持续失败时减少后续调用。网关返回 504 后，下游工作仍可能继续。
- [ ] **请求体大小**　按接口约定设置上限，超限时尽早返回 413。讨论中的 1 MiB 仅为示例。
- [ ] **CORS**　有独立浏览器前端后再确定允许的来源、方法、请求头和预检处理。Postman 成功不能证明浏览器跨域请求可用。
- [ ] **Gateway 监控**　用现有 Prometheus 和 Grafana 观察请求量、延迟、4xx、5xx、限流拒绝、活跃连接和上游健康。区分网关产生的 429 和后端返回的 429，前者不会出现在 Submission 的请求指标里。

## 11. 负载均衡、HPA 和资源管理

**谁分配请求？** 外部流量经 Envoy Proxy，通常可按 HTTP 请求选择就绪的后端 Pod。内部 Submission 通过 Inventory Service 的 ClusterIP 调用，通常按连接分配。复用同一 TCP 长连接时，多次请求可能一直落在同一 Pod，不能用一次长连接的分布判断负载均衡失效。

**谁决定副本数？** HPA 控制器根据指标调整 Deployment 的期望副本数。新 Pod 通过 Readiness 检查后才会正常接收流量。手动扩容也能使用负载均衡。当前五个业务服务均为单副本，已验证滚动更新，尚未验证常态多副本分流。

**指标从哪里来？** 基于 CPU 利用率的 HPA 通常通过 Metrics Server 获取 Kubelet 资源指标，利用率以 CPU request 为基准。检查时集群没有 metrics.k8s.io API，kubectl top 不可用，五个服务也均未设置 CPU request。已有 Prometheus 不会自动提供此 API。

举例：两个 Pod 各申请 500m CPU，各使用 400m，平均利用率为 80%。目标为 60% 时，简化计算为向上取整（2 × 80% ÷ 60%）= 3 个副本。实际还会考虑容差、指标缺失、就绪状态和稳定窗口。示例数值尚未应用。

- [ ] **资源预算**　安装 Metrics Server，确认 kubectl top 可用。依据实际 CPU、堆、非堆、线程和 Java Agent 占用确定 requests 与 limits，先试一个服务。此前 JVM 调优建议未实施。
- [ ] **多副本验证**　先临时扩到两个 Pod，分别检查外部请求与内部新连接分布、单 Pod 离线后的可用性及滚动更新。Auth 扩容前检查登录会话和授权状态共享。
- [ ] **HPA**　配置最小和最大副本数、CPU 目标与缩容稳定窗口，压测扩容及恢复。另行评估 Kafka Lag 驱动的扩缩容，先补消费组指标，再评估 KEDA 或指标适配器及分区数限制。
- [ ] **PDB**　多副本后再评估维护时允许的中断数量。三个副本保留两个可用是示例。PDB 约束遵循驱逐 API 的自愿中断，不能抵御节点宕机。单副本要求始终保留一个可能阻塞维护。

## 12. Namespace 与环境隔离

当前集群有 8 个 Namespace，按功能划分，尚未创建独立测试或生产环境。

| Namespace | 当前用途 |
| --- | --- |
| inventory | 五个业务服务、Gateway 和路由等项目资源 |
| envoy-gateway-system | 网关控制器、代理和限流服务。Redis 实例在 Compose 中 |
| monitoring | Prometheus、Grafana、Jaeger、Alertmanager 和相关控制器 |
| default、kube-system、kube-public、kube-node-lease、local-path-storage | 默认空间、系统组件、公共信息、节点租约与本地存储 |

**每个环境都要复制整套基础设施吗？** 开发和测试可以复用镜像、控制器及监控平台，各自部署业务工作负载和配置。Namespace 本身不会隔离共享数据库、消息、缓存或网络访问。

- [ ] **环境隔离 TODO**　需要测试环境时再规划 inventory-dev、inventory-test。分别管理 Deployment、Service、ConfigMap、Secret、OAuth2 客户端、issuer 和回调地址。共用网关时按域名区分路由，核对跨命名空间挂载权限、JWT 策略和独立限流额度。
- [ ] **共享基础设施的数据隔离**　MySQL 分库分账号，Kafka 分 Topic、消费组和权限，Redis 分 Key 前缀和访问权限。监控按环境区分指标、Trace、看板和告警，更新当前限定 inventory 的 PodMonitor 与规则，避免把两个环境的数据合并。生产环境另行评估独立集群和数据资源。
- [ ] **NetworkPolicy TODO**　现有 [管理端口策略](k8s/monitoring/network-policy.yaml) 限制管理端口入站来源，业务端口仍较开放。OAuth2 校验业务身份和权限，网络策略限制连接来源与目标。先确认网络插件实际执行策略，再按 Gateway、服务互调、DNS、监控及外部依赖列出允许路径，逐步收紧并验证允许和拒绝两类连接。现有宽松规则需一并调整，避免多条允许规则叠加。
