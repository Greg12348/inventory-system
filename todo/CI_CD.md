# Jenkins 微服务 CI/CD 流水线

**TODO，尚未实施。** 使用 Jenkins，目标覆盖 5 个服务。现有本地镜像导入流程保留，业务服务的 Helm Chart 待创建。

## 持续集成

- [ ] 在仓库根目录创建声明式流水线 `Jenkinsfile`，配置 Jenkins Multibranch Pipeline 和仓库 Webhook。使用独立 Agent 执行 PR 构建，隔离发布节点和凭据。

- [ ] Pull Request 触发 Java 21 和 Maven 构建。先在根目录执行 `mvn clean install`，安装公共模块并验证四个业务服务，再用 `mvn -f auth-service/pom.xml clean verify` 验证独立构建的 Auth。
- [ ] 在隔离环境中准备测试依赖，确认单元测试和集成测试均被执行，核对 `*IT` 测试报告。归档测试结果和 JaCoCo 覆盖率报告。
- [ ] 将覆盖率报告提交 SonarQube，依据实际基线设定质量门槛。验证测试或质量检查失败时阻止发布。

## 持续交付

- [ ] 主分支通过检查后，为五个服务构建 Docker 镜像，使用提交 SHA 标记，推送至镜像仓库并记录摘要。通过 Jenkins Credentials 管理凭据，仅在受信任的发布阶段按需绑定。
- [ ] 基于现有 Kubernetes 清单创建业务 Helm Chart。为目标环境配置镜像仓库、拉取策略和 Secret 引用，保留健康探针及追踪配置。
- [ ] 使用可访问目标集群的 Jenkins 部署 Agent，明确指定测试集群和命名空间。先校验 Helm 渲染结果，再滚动部署并检查就绪状态、授权库存查询和 Kafka 测试事件。
- [ ] 在测试环境演练发布失败和版本回滚，确认上一版本恢复可用。数据库变更单独验证向后兼容性。

## 验收与简历指标

- [ ] 保存成功构建、测试失败阻断、部署和回滚的运行记录。实测流水线耗时、部署耗时和回滚恢复时间后，再将量化成果写入简历。
