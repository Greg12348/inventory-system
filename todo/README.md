# 项目 TODO 索引

- [ ] [Submission 图片上传与审批查看](SUBMISSION_IMAGES.md) · 已有建表脚本和存储接口，待实现存储适配器与业务 API。默认关闭，仅做代码练习。

- [ ] [Submission 员工问答 Agent API](SUBMISSION_AI_AGENT.md) · 复用现有文库解答提交问题，结合只读工具查询本人申请。

- [ ] [Jenkins CI/CD 流水线](CI_CD.md) · 自动构建与测试、质量检查、镜像发布、Kubernetes 部署和回滚。
- [ ] [AWS 微服务部署](AWS_DEPLOYMENT.md) · Jenkins 推送 ECR、Helm 部署 EKS、VPC 与 ALB 网络规划、IAM 权限和托管数据服务。

- [ ] [MySQL 索引性能对比](MYSQL_INDEX_BENCHMARK.md) · 实测待审批列表查询优化前后的耗时，核实简历草稿中的 45%。

- [ ] [MongoDB 迁移](MONGODB_MIGRATION.md) · 确认动态凭证和独立审计需求后，评估迁移 Submission 和 Approval。
- [ ] [Redis 库存查询缓存](REDIS_INVENTORY_CACHE.md) · 在 Inventory 按门店和商品缓存查询结果，可独立于 MongoDB 迁移实施。
