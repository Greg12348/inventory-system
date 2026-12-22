# adjustment-submission-service

Spring Boot 4.1.2 submission service using Maven and Java 21.

## 清理配置最新变更

auth已改为标准OAuth2/OIDC授权码+PKCE，仍保留sub/roles/storeIds及同一issuer/JWKS/audience，submission无需改接口权限。请改用新版inventory-oauth2-pkce-security.postman_collection.json，旧自定义登录集合不再适用。

按用户要求，测试清理现在默认启用且无截止时间。移除了expires-at配置及时间检查，旧TEST_DATA_CLEANUP_EXPIRES_AT不再生效。仍要求EMPLOYEE身份且只能删除本人记录。可通过TEST_DATA_CLEANUP_ENABLED=false显式关闭；修改后重启生效。旧运行配置如设置了false，需要移除该覆盖。

## 员工认证与授权（2026-11-13）

本服务现在只向 EMPLOYEE 角色开放员工接口，所有业务请求需携带 `Authorization: Bearer <accessToken>`。先启动 dev profile 的 auth-service 并登录获取 Token；本服务的 MySQL 启动方式不变。

- 使用JWKS验签并校验issuer、audience、有效期及身份字段。
- `sub`为员工ID，`roles`为角色，`storeIds`为门店范围；映射集中在security/CurrentEmployee。
- 提交Body移除employeeId；历史、撤回和通知接口移除employeeId查询参数，使用登录身份。旧参数即使传入也不能改变身份。
- 提交和库存查询仅允许所属门店；详情/撤回只允许本人申请；通知只允许本人数据。
- 缺少或无效Token返回401，角色/门店越权403，非本人申请或通知404，撤回非PENDING申请409。
- pending、approve 和 reject 只接受 Approval 代表 Manager 换取的委托令牌，分别要求 submission.pending.read、submission.approve 和 submission.reject。经理访问员工接口仍返回 403。
- 测试清理限EMPLOYEE且只能删除本人记录，仍默认关闭、到期自动失效。GET `/api/test-data/adjustment-requests` 可只读预检，DELETE同路径加`/{requestId}`删除；开关关闭或到期返回404，可用时成功204。Collection只清理本轮创建ID，不修改已有数据。
- HTTP 和 Service 层分别检查委托权限。审批和拒绝在获取写锁后核对申请所属门店，跨店返回 403。状态变更和员工通知共享同一个事务。
- submission调用inventory的内部服务Token尚未接入。

环境变量：`AUTH_JWT_ISSUER`默认`http://localhost:8085`，`AUTH_JWKS_URI`默认`http://localhost:8085/oauth2/jwks`，`AUTH_JWT_AUDIENCE`默认`submission-service`。

角色/门店是Token签发时的快照，变更不会自动更新旧Token。auth重启后需重新登录。仅使用请求头Bearer认证，不使用Cookie登录。

新增EmployeeHttpSecurityTest、EmployeeAuthorizationTest、EmployeeJwtValidationTest并更新旧测试。自动化测试留给用户手动执行；本次只执行跳过测试的package（含测试编译），未改Postman。

**下方为历史接口说明，其中employeeId请求参数及审批/测试清理开放状态已由本节替代。**

Development context: [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md).

Run from this directory:

```shell
mvn spring-boot:run
```

Build:

```shell
mvn clean verify
```

Port: 8081.

Inventory lookup: `GET /api/stores/{storeId}/products/{productId}/inventory`.
Start MySQL and inventory-service first. The downstream base URL defaults to
`http://localhost:8084`; override it with `INVENTORY_SERVICE_BASE_URL` if needed.
Returns store/product identifiers, SKU, name, unit, quantity on hand and reorder point.
Errors use ProblemDetail: invalid input 400, missing inventory 404, downstream unavailable 503.
This lookup does not create a submission or modify inventory.

Submission API: `POST /api/adjustment-requests`.
Query one submission with `GET /api/adjustment-requests/{requestId}`.
Returns 200 with full details and rejectionDescription when present. Missing submissions return 404/SUBMISSION_NOT_FOUND and malformed UUIDs return 400/INVALID_INPUT.
The detail endpoint currently queries by UUID; employee identity-based access checks are pending.
Body: `employeeId`, `storeId`, `productId`, `requestType`, `quantity`, `description`.
Types: `MISSING`, `DAMAGE`, `EXPIRED`, `SPOILAGE`, `THEFT`, `OTHER`.
IDs and quantity must be positive; description is required (max 500 characters).
Before starting submission-service, run `docker compose up -d --wait submission-requests-mysql` from the repository root.
The local database is `submission` at `localhost:3307` with user `submission`.
Spring reads the local MySQL password from the root `.env`.
Each valid request is saved to `adjustment_submissions` with status `PENDING`.
After the database write succeeds, the endpoint returns `201 Created` with `requestId`, `status` and `submittedAt`.
Invalid input returns `400 / INVALID_INPUT`.
Reposting the form creates a new request.

Approve a pending submission with `POST /api/adjustment-requests/{requestId}/approve`.
Reject it with `POST /api/adjustment-requests/{requestId}/reject` and a required JSON body such as `{"description":"缺少证明材料"}`.
The rejection description must be nonblank and at most 500 characters. It is saved separately as rejection_description and returned as rejectionDescription in the decision response and history.
Both endpoints return 200 with requestId, status and submittedAt.
Use the UUID returned by submission. The approve endpoint requires no body. Missing records return 404/SUBMISSION_NOT_FOUND,
processed records return 409/SUBMISSION_ALREADY_PROCESSED, and malformed UUIDs return 400/INVALID_INPUT.
Each decision executes in a transaction with a pessimistic row lock.
For existing databases, apply `sql/add-rejection-description.sql` before restarting the service.
Manager authentication and authorization are pending.

Each approval or rejection also creates a notification for the submission's employee within the same transaction.
The notifications table stores employee_id, submission_id, notification_type, title, message, created_at and read_at.
A NULL read_at indicates unread. Rejection notifications include the rejection reason.
One notification is allowed per submission. Repeated decisions return 409 before creating another notification.
For existing databases, apply sql/create-notifications.sql before restarting the service.
Notifications are created for new decisions. Historical decisions are not backfilled.
Notification polling uses `GET /api/notifications?employeeId=1001&page=0&size=20&unreadOnly=false`.
Notifications are ordered by createdAt and id descending. Set unreadOnly=true to return only rows whose readAt is NULL.
The default page is 0, size is 20 (allowed 1–100), and unreadOnly is false.
The list response includes content, page, size, totalElements and totalPages. Counts reflect the current filters.
Mark one as read with `PATCH /api/notifications/{notificationId}/read?employeeId=1001`, with no body.
Mark all currently unread notifications with `PATCH /api/notifications/read-all?employeeId=1001`, with no body.
Poll `GET /api/notifications/unread-count?employeeId=1001` for a 200 response such as `{"unreadCount":3}`.
The database counts unread rows for the employee without loading notification content. Zero unread notifications returns unreadCount=0.
It returns 200 and `{"updatedCount":3}` for three updated rows, or updatedCount=0 if none matched.
A transactional bulk update only touches the employee's unread rows created at or before the operation's timestamp, preserving existing readAt values.
Both return 200. Empty list pages have an empty content array; missing or other-employee notifications return 404/NOTIFICATION_NOT_FOUND.
Responses include read and readAt; unread notifications have read=false and readAt=null. Listing preserves read state.
Repeated read requests retain the first readAt. A transaction and row lock serialize concurrent read requests.
employeeId is currently supplied by the caller for development. Employee authentication must supply the ID before access can be restricted to the signed-in employee.

## Postman test-data cleanup

`DELETE /api/test-data/adjustment-requests/{requestId}` deletes the matching notifications and submission in one transaction.
Use the requestId created by the current test run. A successful delete returns 204, a missing or previously deleted request returns 404, and an invalid UUID returns 400 while the endpoint is available.

The endpoint defaults to disabled. To enable it, set these application properties and restart the service:

```properties
test-data.cleanup.enabled=true
test-data.cleanup.expires-at=2026-11-12T00:00:00Z
```

Choose a future UTC deadline. The equivalent environment variables are TEST_DATA_CLEANUP_ENABLED and TEST_DATA_CLEANUP_EXPIRES_AT.
Setting enabled=false and restarting disables cleanup. After the configured deadline, requests return 404/TEST_DATA_CLEANUP_UNAVAILABLE without restarting.
The deadline defaults to the Unix epoch, so enabling cleanup alone leaves it unavailable.
There is no API key check. While enabled and unexpired, callers with access to this endpoint can delete the specified request and its notifications.
All tables and indexes are retained.

Submission history is available at `GET /api/adjustment-requests?employeeId=1001&page=0&size=20`.
Optional filters are status (PENDING, APPROVED or REJECTED), from and to (ISO 8601 instants such as 2026-11-01T00:00:00Z).
Time bounds are inclusive. Either bound may be omitted. A reversed range returns 400/INVALID_INPUT.
Pages start at zero, default to 20 rows and allow sizes from 1 to 100.
History returns content, page, size, totalElements and totalPages. Clients must read the list from content.
Pending submissions are available at `GET /api/adjustment-requests/pending?page=0&size=20`.
Pass an optional positive storeId to filter one store, for example `/api/adjustment-requests/pending?storeId=1&page=0&size=20`.
Omitting storeId queries all stores. A store with no matching pending submissions returns an empty content array.
Store filtering currently uses a caller-provided ID; manager authorization must enforce which stores a manager may access.
Pages start at zero, and size ranges from 1 to 100. Results are ordered by submittedAt descending and id descending.
The response includes content, page, size, totalElements and totalPages.
The composite index idx_submission_status_time covers status and the two sort fields.
For an existing database, apply `sql/add-pending-index.sql` to add the index.
History results are filtered by employee ID and ordered newest first, with id as a tie-breaker. No matching rows returns an empty content array and zero totalElements.
The employee ID is a development input. When employee authentication is added, derive the ID from the authenticated identity before exposing this endpoint to employees.
