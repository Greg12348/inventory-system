# Docker Desktop 上的 Kafka JWKS 入口

Compose 中的 Broker 通过 `https://host.docker.internal:443/oauth2/jwks` 获取公钥。Envoy 终止 TLS，只有匹配主机名、GET 方法和精确路径的请求会转到 `auth-service:8085`。主机名匹配不限制调用方身份。JWKS 是公开验签公钥，入口不要求调用者先提供 JWT。

Approval 和 Aggregation 的 Kafka 客户端仍通过 Pod 内的 TCP 转发访问 Auth 的 8445 端口。JWT issuer 仍为 `http://localhost:8085`。这个变更只涉及 Broker 读取公钥的链路。

## 统一部署时的顺序

在仓库根目录执行，前提是本地 Auth、inventory 命名空间和 Envoy Gateway 已就绪。开发环境复用现有的 Auth 证书及其私钥，Kafka truststore 不变。生产环境应为网关使用独立证书及密钥，并按实际域名配置。

1. 用 JDK 21 运行 `java k8s/InstallGatewayTls.java`，从本机 .env.kafka 读取证书并直接写入 docker-desktop 的 TLS Secret。证书轮换后重新运行。
2. 应用 `kubectl --context docker-desktop apply -f k8s/gateway.yaml -f k8s/kafka-jwks-route.yaml`。确认 Gateway 已 Programmed，路由已 Accepted、ResolvedRefs，且从 Docker 网络能通过现有 CA 验证 HTTPS 并获取公钥，再切换 Broker。
3. 执行 `docker --context desktop-linux compose --env-file .env --env-file k8s/kafka-gateway.env up -d --no-deps kafka`。单 Broker 重建期间会短暂中断，保留原数据卷。确认当前 shell 未设置覆盖文件的 AUTH_KAFKA_PORT。
4. 检查 Broker 的 JWKS 刷新日志及 Kafka OAuth2 连接。后续管理该 Compose 环境时继续使用这两个 env 文件，否则下一次重建可能恢复到原来的 8445。

回到 Windows 本机 Auth 模式前，先恢复本机 HTTPS 8445 服务，再使用原来的 Compose 配置重建 Broker。
