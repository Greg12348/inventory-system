# adjustment-submission-service Codex 记录

## 2026-12-12 审批链路与下一步

- 端口 8081，MySQL `3307/submission`。员工接口保持本人及门店校验。历史记录里的 pending、approve、reject 全部 denyAll 已过时。
- 这三个接口分别要求 `submission.pending.read`、`submission.approve`、`submission.reject`。见 `SecurityConfig`、`ApprovalAccess` 和 `AdjustmentSubmissionServiceImpl`。必须是 Approval 代表 Manager 换取的令牌。查询默认限制在授权门店集合内，决定前获取申请写锁，再校验实际门店。
- 新版审批同步写 operation_id、manager_id、decided_at 和通知。合法重放返回首次结果。写请求强制校验 Idempotency-Key 和 Approval-Version，撤回与版本作废共用申请行写锁。服务只读和作废分别授权。已有库需 [迁移](sql/v2-approval.sql)。本轮未编译、测试或迁移。见 [实施记录](../adjustment-approval-service/OUTBOX_IMPLEMENTATION.md)。
- 现有测试清理只删除 Submission 内本人申请和通知，无法清理 Approval 或 Auth 库。执行有写入的集成测试须隔离数据、清理并验证快照。

## 2026-11-13 员工安全接入

### 最新覆盖：清理默认启用且不限时

- 用户明确要求所有cleanup默认启动、无时间限制。enabled默认改true，删除expires-at字段、配置及时间判断。
- 保留显式enabled=false关闭能力、员工认证、本人归属、事务及行锁。
- 旧截止时间环境变量不再使用；IDEA/终端中的enabled=false仍会覆盖默认值，需移除后重启。
- 清理Controller及安全测试已适配，package及测试编译通过，未执行测试。

### 后续：恢复受限测试清理

- 用户授权恢复测试删除，以便Postman创建/撤回后清理本轮数据。
- 沿用DELETE /api/test-data/adjustment-requests/{requestId}，默认关闭+未来截止时间双条件不变，无额外密钥。
- Security只允许EMPLOYEE访问该DELETE及新增只读GET可用性预检。Service在写锁内检查employeeId归属，非本人404，事务内先删通知再删申请。
- 更新清理Service/MVC/安全过滤链测试，package含测试编译通过，未执行JUnit。
- 生成54请求with-cleanup Collection：预检、基线、创建本轮ID、越权拒绝、本人撤回、删除、全分页前后对比。未实际执行或删除业务数据。
- 中断或过期不能保证自动恢复，需保留创建响应ID后重试清理；不把日志/内部计数器等运行痕迹算作业务状态恢复。

- 用户要求仅员工权限，先实现代码，不改Postman。
- Resource Server通过JWKS验证签名和issuer/audience/exp及员工字段，仅开放EMPLOYEE角色的员工接口。
- EmployeeIdentity/CurrentEmployee集中映射sub、roles、storeIds；EmployeeTokenValidator校验身份结构。
- 提交DTO移除employeeId；历史、撤回及通知Controller移除员工ID参数，改从登录身份获取。
- Service检查提交/库存门店范围及详情归属；历史/通知/撤回检查当前员工身份，撤回保留事务和悲观锁。
- approve/reject/pending及测试清理HTTP禁止，审批相关Service也通过方法安全denyAll，保留实现待迁移。
- 无效身份401，角色/门店越权403，非本人申请/通知404，非PENDING撤回409。
- 更新原Service/MVC测试fixture，新增HTTP过滤链、真实JWT验签和业务越权测试；package及测试编译通过，未运行JUnit。
- 未改Postman，未操作实际业务数据；库存内部服务Token尚未接入。
- 下方为历史记录，employeeId请求输入及无认证接口说明已经过时。

历史记录更新日期：2026-11-09。

## 当前功能

- 新增GET /api/notifications/unread-count?employeeId=1001，返回200及unreadCount（long）。Repository通过countByEmployeeIdAndReadAtIsNull直接计数，不加载通知内容。无未读记录返回0，非法员工ID400/INVALID_INPUT。员工身份仍为开发输入。
- Service/MVC测试覆盖正常值、0、非法输入和long计数，package编译通过，未运行测试。

- 新增PATCH /api/notifications/read-all?employeeId=1001，无Body，返回200及updatedCount。按员工批量更新read_at为空且created_at不晚于本次时间的通知，保留已有首次阅读时间，重复请求或无未读通知时更新0行。
- 使用事务内JPQL update执行；新增响应DTO、Service方法和Controller入口。员工ID继续为开发输入，登录权限待接入。Service/MVC测试已补充，package编译通过，未运行测试。

- 新增GET /api/adjustment-requests/{requestId}，复用AdjustmentSubmissionHistoryItem返回完整详情及拒绝原因。普通只读findById，不加审批写锁。存在200，不存在404/SUBMISSION_NOT_FOUND，非法UUID400/INVALID_INPUT；员工身份归属授权待接入。Service/MVC测试已补充，package编译通过，未运行测试。

- 通知列表新增分页及unreadOnly参数。GET /api/notifications?employeeId=1001&page=0&size=20&unreadOnly=true，仅查询该员工read_at为NULL的通知；默认unreadOnly=false查询所有状态，page默认0、size默认20且范围1～100。保持createdAt/id降序，返回NotificationPageResponse（content/page/size/totalElements/totalPages），总数只统计当前筛选结果。
- 通知Service/MVC测试已同步更新，package编译通过，未运行测试。无需数据库结构变更。旧前端和Downloads的通知列表Postman脚本须从分页响应的content读取数组，单条标记已读响应不变。

- 待审列表GET /api/adjustment-requests/pending新增可选正数storeId，指定时按storeId和PENDING共同查询，不传时保留全门店查询。分页和排序不变，无记录返回空分页，非法参数400。门店归属授权尚未实现。
- Service/MVC测试同步补充门店参数、无记录及非法ID，package编译通过，未运行测试，数据库结构不变。

- 员工历史 GET /api/adjustment-requests 现在分页返回SubmissionPageResponse，参数employeeId必填，page默认0、size默认20且最大100，status/from/to可选。状态取PENDING/APPROVED/REJECTED，from/to为ISO时间且包含边界，倒置400/INVALID_INPUT。按submittedAt/id降序。
- Repository使用JpaSpecificationExecutor组合实际提供的筛选条件，始终限定employeeId。响应从旧数组改为content/page/size/totalElements/totalPages，旧前端及Downloads中的员工历史断言需要读取content。数据库结构不变。
- 已调整Service和MVC测试，覆盖默认分页、空页、组合筛选、非法状态/时间/分页及时间倒置，package编译通过，未运行测试。

- 已实现两个通知API：GET /api/notifications?employeeId=1001 返回员工全部通知（createdAt/id降序）；PATCH /api/notifications/{notificationId}/read?employeeId=1001 标记单条已读。返回NotificationResponse，包含read及readAt；列表查询不改变已读状态。
- 标记已读时按notificationId和employeeId共同查找并加行锁，在事务中只设置首次readAt。不存在或不属于该员工返回404/NOTIFICATION_NOT_FOUND，非法参数400/INVALID_INPUT。employeeId仍为开发输入，实际登录身份限制待接入。
- 新增NotificationService接口/Impl、Controller、DTO、异常处理及Service/MVC测试，package通过，未运行测试。通知查询不需要数据库结构变更。

- 新增专用测试清理 DELETE /api/test-data/adjustment-requests/{requestId}，默认关闭。test-data.cleanup.enabled 与 expires-at（UTC Instant）同时决定可用性，开关改动重启生效，到期每次请求自动拒绝。无密钥校验，遵循用户明确要求。
- TestDataCleanupAccess拦截器在参数解析前检查开关/到期时间，Service重复检查直接调用。不可用404/TEST_DATA_CLEANUP_UNAVAILABLE；可用时成功204，不存在或重复删除404/SUBMISSION_NOT_FOUND，非法UUID400/INVALID_INPUT。
- 清理Service使用事务与申请行锁，先按submissionId删除通知并flush，再删除申请，保留表结构。默认失效时间1970-01-01T00:00:00Z。用户需同时启用并设置未来截止时间后使用。
- 新增清理Service及MVC测试，package编译通过，未运行测试，未执行任何实际数据删除。

- 新增 notifications 表及 Notification/NotificationRepository。approve/reject 在现有同一事务里创建给申请员工的通知，拒绝通知含原因；read_at默认为NULL表示未读。submission_id唯一且外键关联申请，按员工/时间及员工/已读时间建立索引，重复审批不生成通知。
- 初始建表脚本同步更新，现有库使用sql/create-notifications.sql升级。只为新审批生成通知，历史记录尚未补发。通知查询、未读数量和标记已读API留待后续实现。
- Service单元测试补充通知接收人、关联申请、类型、未读状态和失败传播，自动化测试仍由用户手动运行。

- 拒绝接口现在要求 JSON Body 的 description 非空、最多500字符，使用@Valid校验。原因单独保存在 rejection_description 字段，响应和历史查询返回 rejectionDescription（空值时省略），员工原申请 description 保留。Entity也校验直接调用的拒绝原因。
- 初始SQL和现有库升级脚本sql/add-rejection-description.sql已添加。旧记录该字段可空。相关测试已适配，仍由用户手动运行。

- 新增本服务 POST /api/adjustment-requests/{requestId}/approve 和 /reject，只允许 PENDING→APPROVED 或 PENDING→REJECTED。返回200及申请编号/状态/原提交时间。404/SUBMISSION_NOT_FOUND、409/SUBMISSION_ALREADY_PROCESSED、无效UUID400/INVALID_INPUT。
- 决策通过事务及Repository悲观写锁串行处理同一申请，实体拒绝覆盖最终状态。无数据库结构变更，无库存扣减，经理认证/授权待接入。Service/MVC测试已补充，package成功，未运行测试。

- 新增 GET /api/adjustment-requests/pending?page=0&size=20，查询全部门店的 PENDING 申请，按 submittedAt/id 降序分页。页码从0开始，每页1到100条，默认20；返回 content/page/size/totalElements/totalPages。尚无经理身份或门店权限限制。
- 初始建表脚本添加 idx_submission_status_time(status, submitted_at DESC, id DESC)；现有库已执行 sql/add-pending-index.sql 添加索引。Service/MVC测试已补充，仍留给用户手动运行。

- GET /api/adjustment-requests?employeeId=1001 查询指定员工的申请。Repository 按 employeeId 过滤，按 submittedAt 降序，时间相同时按 id 降序。无记录返回空数组。当前员工 ID 由请求提供，仅用于开发；接入员工认证后从登录身份获取。

- 提交申请保存到独立 MySQL 的 adjustment_submissions 表，状态 PENDING。保存成功即返回 201 和本地申请的 UUID、状态、提交时间。重复提交会新建记录。
- 本地数据库通过 docker compose up -d --wait submission-requests-mysql 启动，端口3307，库/用户 submission，密码读取根 .env。已验证 Docker 健康检查和应用 JPA 表校验，两个模块均打包成功，自动化测试留给用户手动运行。

- 已移除审批转发及 approval 的接收占位接口。提交测试验证 201/PENDING、入库字段、保存失败和输入校验。

- 提交库存调整申请时无需调用 inventory-service 校验商品是否在该门店或库存是否足够。独立库存查询接口继续供按需查询使用。

- 2026-11-10：按用户要求统一Client接口/实现分离。InventoryClient改为接口，HTTP调用迁移到client.impl.InventoryClientImpl（@Component），Service和Mockito测试使用接口。

### 历史记录（以下为早期开发阶段）

#### 撤销员工门店数据库（2026-11-10）

- 用户取消本地员工数据库及归属查询方案。已删除员工/门店实体、Repository、EmployeeStoreService/Impl、异常、SQL种子和对应测试，移除submission的JPA/MySQL依赖、数据源配置以及Compose的submission-mysql服务；恢复提交Controller无参框架和原测试。
- 保留employeeId字段、输入校验、库存查询及提交/approval接口框架；合法提交仍501。库存存在/足够校验之前仅讨论，尚未实现。
- clean package通过（跳过测试，含测试编译），未执行测试。
- Docker未运行，无法停止/移除先前创建的inventory-submission-mysql-1容器；inventory_submission_mysql_data卷保留。Compose已不再引用它们。需要用户启动Docker后才能进一步清理，不能声称Docker资源已删除。
- 后续认证确认员工身份、授权确认门店访问范围，尚未确定认证/授权方案，不自动重新引入员工数据库。

- 2026-11-10：用户要求提交Body新增employeeId（Long，必填且正数）。ApprovalReviewRequest将submittedBy替换为employeeId，Service submit只接收request，员工ID从request读取。暂不指定manager，由approval按门店权限决定实际审批人。接入登录后需调整身份来源。扩展MVC测试覆盖员工ID缺失/null/零/负数/非数字/溢出；仍未编写提交Impl，合法请求仍501。

- 2026-11-10：所有现有API统一声明式HTTP输入校验。库存GET对storeId/productId加@Positive，提交POST保留@Valid及DTO约束；Advice处理HandlerMethodValidationException并返回400/INVALID_INPUT及errors字段。Service保留防御式校验，保护非HTTP调用。
- 已扩展InventoryQueryControllerTest以验证零/负数ID不进入Service；新增AdjustmentSubmissionControllerTest覆盖六种类型、必填/正数/说明长度、错误JSON和枚举，合法提交仍501。两服务test-compile成功；按要求未执行测试。

#### 提交申请框架（2026-11-10）

- 按用户要求只创建框架，不编写具体Impl。POST /api/adjustment-requests 接收storeId、productId、requestType、quantity、description。类型MISSING/DAMAGE/EXPIRED/SPOILAGE/THEFT/OTHER；ID/quantity必填正数、description非空且最多500字符。
- 新增AdjustmentSubmissionRequest/Response、ApprovalReviewRequest、AdjustmentType/Status、AdjustmentSubmissionService接口及ApprovalClient接口。requestId暂采用UUID，员工身份使用String，审批传输契约为草案，待具体实现确认。
- 新Controller使用@Valid校验，但暂不注入未实现Service，合法输入返回501，非法Body/字段返回统一400/INVALID_INPUT及字段errors。未保存申请、未调用approval、未扣库存，未引入登录或持久化方案。
- 后续Impl需要从验证后的登录身份获取submittedBy，生成申请编号/时间，保存并可靠交付approval；成功后才返回201。审批通过前不扣库存；上报无需强制查inventory。
- 添加validation依赖及Body错误处理；mvn -DskipTests test-compile通过，未执行自动化测试。

### 已有库存查询

- 已添加带中文注释的 InventoryQueryServiceImplTest（9个用例：成功、6种空/零/负数ID、404/503异常传递）和 InventoryQueryControllerTest（8个用例：200字段、400/404/503错误格式、4种参数转换失败）。Mock Client或Service，不访问数据库/下游，不启动端口；未测试真实HTTP Client行为。
- mvn -DskipTests test-compile通过，按用户要求未运行测试，留给用户IDEA手动运行；根目录可执行 mvn -f adjustment-submission-service/pom.xml test。

- Java21、Spring Boot4.1.2、Maven，端口8081，包com.libo.inventory.submission。
- 用户仅要求独立库存查询；缺损上报本身无需先查询库存。本次未实现申请提交或持久化。
- GET /api/stores/{storeId}/products/{productId}/inventory。
- 调用链：InventoryQueryController → InventoryQueryService → InventoryQueryServiceImpl → InventoryClient → inventory-service HTTP GET /api/stores/{storeId}/products/{productId}。
- 使用RestClient，3秒连接超时、5秒读取超时。application.properties 中 inventory-service.base-url 默认http://localhost:8084，可通过INVENTORY_SERVICE_BASE_URL覆盖。
- 独立InventoryResponse DTO使用Lombok @Data，返回storeId、productId、sku、name、unit、quantityOnHand、reorderPoint，忽略下游其他字段，不依赖inventory服务Java类。
- GlobalExceptionHandler返回ProblemDetail：非法ID400/INVALID_INPUT，不存在404/INVENTORY_NOT_FOUND，下游超时、连接失败、5xx等503/INVENTORY_SERVICE_UNAVAILABLE。不透传下游错误正文。
- Maven package编译成功（跳过测试）。临时运行两服务并连接真实MySQL验证200/404，另验证非法ID400及下游不可用503；临时进程已停止。
- 后续遵循用户的接口/实现分离、Lombok、测试中文注释习惯。用户此前要求自动化测试留给自己手动运行。

## 启动与测试

1. 根目录 docker compose up -d --wait mysql。
2. 启动inventory-service（8084，无需profile）。
3. 启动AdjustmentSubmissionApplication（8081）。
4. Postman GET http://localhost:8081/api/stores/1/products/1/inventory。

继续开发前检查git状态；未经用户要求不提交、推送或合并。
