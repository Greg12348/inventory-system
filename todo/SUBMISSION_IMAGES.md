# Submission 图片上传与审批查看

**图片功能默认关闭。** 仅做代码练习。无需部署 MinIO、创建 AWS 资源、配置凭证或连接真实 S3。图片元数据留在 MySQL，此功能可独立于 MongoDB 迁移实施。

## 已完成

- [x] 在 [初始化脚本](../adjustment-submission-service/sql/init-submissions.sql) 和 [增量脚本](../adjustment-submission-service/sql/create-submission-images.sql) 中定义 `submission_images`，尚未执行建表。
- [x] 创建 [common-storage](../common/common-storage)，定义 `ObjectStorage` 接口和 `@ConditionalOnImageStorageEnabled` 条件注解。
- [x] Submission 引入通用模块，设置 `storage.image.enabled=false`。

- [x] 同一 POST /api/adjustment-requests 保留 JSON 提交，开启图片后支持 multipart/form-data。request 部分使用 application/json，可重复传入 images 文件，最多 5 张，单张至多 5 MiB。
- [x] 校验门店、文件大小和 JPEG/PNG 文件头后，通过 ObjectStorage 逐张上传。随后在同一 MySQL 事务中保存申请和有序图片记录。员工归属取自申请。
- [x] 使用 MockMvc 和测试替身验证上传顺序、事务边界和非法图片拦截。

## 后续代码

- [ ] 在 common-storage 中引入 AWS SDK for Java，编写 `S3ObjectStorage`，实现上传、生成限时下载链接和删除。预留 Bucket 和 Region 配置。仅在功能开启时创建客户端和签名组件。
- [ ] 暂缓处理部分上传成功或数据库提交失败后遗留的对象。
- [x] 员工详情和 Manager 审批详情按顺序返回图片元数据。Approval 通过委托令牌调用 `approval-snapshot?includeImages=true`。默认快照不查询图片。
- [ ] 在 Submission 完成权限校验后签发 S3 短期访问链接。暂不读取实际图片，Kafka 事件沿用现有结构。
- [ ] 验证实际数据库回滚、查看权限及开关关闭时的服务启动。
