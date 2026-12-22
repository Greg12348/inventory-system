# Inventory 本地 Kafka

## 批准事件 V2 升级

`inventory.adjustment.approved` 的 V2 消息移除 `data.requestType`，其余字段和分区键保持不变。按以下顺序升级。

1. 已有 V1 库先运行 [Aggregation 增量 SQL](adjustment-aggregation-service/sql/v2-approved-events.sql)。用 `SHOW CREATE TABLE approved_adjustments` 确认允许版本 1、2，旧列 `request_type` 可空。新库使用初始化脚本，无需该列。
2. 更新全部 Aggregation 实例，确认均能读取 V1 和 V2。旧消息中的类型字段会被忽略。
3. 更新 Approval。新事件使用 V2，已有 Outbox 记录保留原始版本和事件 ID，重试时无需改写。旧版消费者不支持 V2。

夜间汇总发往 Inventory 的事件版本不变。

## 开发环境首次配置

Windows 需要 Docker Desktop、Java 21（含 keytool）、Python 3 和 Maven。项目根目录的
`.env` 和 `.env.approval` 沿用现有 MySQL 和 REST 凭证。仅在全新环境运行
`python kafka/setup.py`。脚本用临时 CA 生成本地证书，生成后销毁 CA 私钥。
生成的 `.env.kafka/` 包含私钥、三个随机客户端密钥和机器相关路径，已由 Git 忽略。
请限制目录访问并安全备份。不要将文件提交到 Git 或复制给其他服务。脚本拒绝覆盖已有目录。
公钥信任库口令 changeit 只用于完整性检查。各私钥库使用独立随机口令。

## 启动顺序

在项目根目录运行 `docker compose up -d --wait auth-mysql`。先启动 Auth dev，保持进程运行。
已有 Auth 进程占用 8085 和 8445 时无需重复启动。

```powershell
mvn -f auth-service/pom.xml spring-boot:run "-Dspring-boot.run.profiles=dev" "-Dspring-boot.run.arguments=--server.address=127.0.0.1"
```

Auth 启动时为新库和已有库注册 OAuth 客户端，密码经 BCrypt 哈希。不会覆盖已有密钥或重启已禁用的账号。
REST 保留原有 issuer `http://localhost:8085`。Kafka 客户端只通过
`https://localhost:8445/oauth2/token` 获取服务令牌。Broker 通过
`https://host.docker.internal:8445/oauth2/jwks` 读取签名公钥。确保 Docker Desktop 可访问宿主机该端口。
Auth 和 Broker 的 issuer 必须一致，JWT 的 aud 为 kafka，sub 对应 ACL 主体。

在另一个终端从项目根目录启动 Broker 和权限初始化任务。

```powershell
docker compose up -d --no-deps --wait kafka
docker compose run --rm --no-deps kafka-init
docker compose ps kafka
docker compose exec -T kafka /opt/kafka/bin/kafka-metadata-quorum.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties describe --status
```

健康检查通过后，状态应为 healthy。单节点 KRaft 同时承担 broker 和 controller，LeaderId 应为 1。无需另起 ZooKeeper。

| 客户端 | bootstrap.servers |
| --- | --- |
| 在 Windows 或 IDEA 中启动的应用 | `127.0.0.1:9092` |
| 内部管理工具（需双向 TLS 证书） | `kafka:29092` |

## 服务身份

宿主机业务入口只接受 SASL_SSL + OAUTHBEARER。内部 Broker 和 Controller 使用双向 TLS。
管理员和节点身份为 CN=kafka-admin 和 CN=kafka。单副本不提供节点故障冗余。

| Client ID | OAuth scope | Kafka ACL |
| --- | --- | --- |
| approval-kafka-producer | kafka.adjustment.write | 指定 Topic 的 Write、Describe |
| aggregation-kafka-consumer | kafka.adjustment.read | 指定 Topic 的 Read、Describe 和 adjustment-aggregation-service 组的 Read |
| aggregation-kafka-dlt | kafka.adjustment.dlt.write | 仅 inventory.adjustment.approved.dlt 的 Write、Describe |

已有证书目录升级时，先执行 `python kafka/add_dlt_secret.py`，它只补齐缺失的 DLT 密钥。
重新构建并重启 Auth dev，运行 `docker compose run --rm --no-deps kafka-init`，再重启 Aggregation。
DLT 默认 3 个分区，保留 30 天。源 Topic 扩分区时同步增加 DLT 分区。

各应用从项目根目录或对应服务目录启动时读取自己的 `.env.kafka/*.properties`。
两个 main 方法限定 Kafka 允许访问的 OAuth 地址。使用自定义启动器时设置 JVM 参数
`-Dorg.apache.kafka.sasl.oauthbearer.allowed.urls=https://localhost:8445/oauth2/token`。
默认令牌有效期 900 秒，Kafka 客户端自动提前刷新。不要把用户 JWT 放进 Kafka 消息。

确认数据库就绪后，在 Approval 进程设置 `APPROVAL_KAFKA_OUTBOX_ENABLED=true`，
在 Aggregation 进程设置 `AGGREGATION_KAFKA_ENABLED=true`。这两个开关默认关闭，
启动后可能投递积压任务并提交消费进度。

## 审批成功事件

`compose.yaml` 中的 `kafka-init` 执行 `kafka/init.sh` 创建 `inventory.adjustment.approved` 并添加 ACL，使用 3 个分区、1 个副本、最小同步副本数 1，按 delete 策略保留 7 天。Broker 已关闭自动建 Topic。

完整执行 `docker compose up -d` 时，初始化容器等 Kafka 健康后运行，成功退出码为 0。只启动 kafka 时，首次建库或更换空卷后需另运行上面的 kafka-init 命令。已有同名 Topic 时跳过创建，修改配置文件不会覆盖现有 Topic 的参数。

## 停止与恢复

```powershell
docker compose stop kafka
docker compose up -d --no-deps --wait kafka
```

消息和集群元数据存放在命名卷 `kafka_data`。保留现有卷及 compose.yaml 中的集群 ID。不要用 `docker compose down -v` 停止 Kafka，该命令还会删除同项目的 MySQL 数据卷。

## 只读检查

```powershell
docker compose logs --tail 50 kafka
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties --list
docker compose exec -T kafka /opt/kafka/bin/kafka-acls.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties --list
```

```powershell
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --command-config /run/tls/admin.properties --describe --topic inventory.adjustment.approved
```
