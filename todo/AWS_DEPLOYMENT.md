# AWS 微服务部署规划

**TODO，目标架构待实施和验证。** 延续 [Jenkins CI/CD 方案](CI_CD.md)，规划将 5 个微服务部署到 AWS 测试环境。保留本地 Docker Desktop 环境。

## 网络与访问控制

- [ ] 确认 AWS 账号、区域、预算和测试资源清理计划。在 VPC 中跨可用区划分公有和私有子网，规划出站访问。
- [ ] 在公有子网部署 Application Load Balancer（ALB），通过 AWS Load Balancer Controller 将外部流量转到 Envoy Gateway。保留现有 API 路由、JWT 验证和限流，避免绕过网关或暴露 Actuator。
- [ ] 将 EC2 工作节点和 RDS 放在私有子网，以安全组限制访问。使用 IAM 分离 Jenkins 镜像推送、集群部署和应用访问 AWS 资源的权限。

## 构建与部署

- [ ] 创建 Amazon EKS 集群及 EC2 托管节点组。明确部署使用的集群上下文和命名空间。
- [ ] Jenkins 通过测试和质量检查后，将按提交 SHA 标记的镜像推送到 Amazon ECR，记录镜像摘要。通过 Helm 部署到 EKS，检查滚动更新和健康探针。
- [ ] 使用 Amazon RDS for MySQL 承载关系型数据，保留各服务的数据库和账号边界。演练数据迁移、备份恢复及回滚。
- [ ] 确定 Kafka 和 Redis 的云端连接方案，验证 Kafka OAuth2、TLS 和 Gateway 分布式限流。替换本地 Docker 地址。

## 按需评估

- [ ] 若启用[调整凭证](MONGODB_MIGRATION.md)，使用私有 S3 存储图片和附件，在业务记录中保存对象键及版本。
- [ ] 评估 ElastiCache 承载 Redis 限流和[库存缓存](REDIS_INVENTORY_CACHE.md)，以及 Amazon MSK 承载 Kafka 时的认证兼容性与成本。
- [ ] 评估 CloudWatch 补充 AWS 基础设施监控的范围，避免与 Prometheus 和 Grafana 重复告警。

## 验收

- [ ] 通过 ALB 验证授权库存查询、未授权访问拦截及审批到汇总的 Kafka 链路。演练失败发布回滚。
- [ ] 保存部署日志、测试结果、耗时和成本。核对实际使用的 AWS 服务后更新简历，测试结束按计划清理临时资源。
