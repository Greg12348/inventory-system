# auth-service 开发记录

## 2026-12-12 MySQL 与 Manager 服务委托

- 当前 dev 连接 Docker MySQL `127.0.0.1:3308/auth`。见 [启动与初始化](README.md)。`schema.sql` 创建缺失表，`DevAccounts` 按 `auth_bootstrap` 一次性初始化四个开发账号和客户端。账号、角色、门店、服务权限、Postman 注册、授权及同意记录已使用 JDBC。浏览器会话仍在内存，签名密钥在独立本地文件。test 使用隔离的 H2。
- `inventory-postman` 使用授权码 + PKCE。按目标申请 `approval.access` 或 `submission.access`。前者受众为 `approval-service`。持有该 scope 的 Employee 仍会被 Manager 接口拒绝。
- `approval-service` 使用 client_secret_basic 和 Token Exchange。`ApprovalDelegation` 校验原授权、Manager、门店、目标服务和单个 scope，限制重复委托。委托令牌含 sub、roles、storeIds、client_id、act.sub，最长 120 秒且不超过原令牌剩余有效期。密钥配置见 README，不把真实密钥、令牌或私钥写进交接记录。
- 已验证 JDBC 测试及临时 MySQL 重启后的有效令牌换票。旧记录中“全部内存”“没有服务客户端”已经过时。
- 新版代码已隔离 Token Exchange 和 Client Credentials，对账只允许 submission.operations.read。作废采用两个独立的可选客户端。已有库需要 [授权迁移](sql/v2-approval-scopes.sql)。本轮未编译、测试或迁移。见 [实施记录](../adjustment-approval-service/OUTBOX_IMPLEMENTATION.md)。

## 2026-11-13：替换为OAuth2/OIDC

- 用户授权替换模拟auth并生成Postman。引入spring-boot-starter-oauth2-authorization-server。
- SecurityConfig两个过滤链：标准协议端点及有Session/CSRF的表单登录；仅dev/test配置。
- OAuth2ServerConfig注册inventory-postman公开客户端，仅authorization_code、强制PKCE，使用现有四个测试账号UserDetailsService。
- JWT标准签发由授权服务器负责，Customizer保留sub员工ID、roles/storeIds及submission-service受众，15分钟有效期。
- JwtConfig提供JWKSource及JwtDecoder，发现、JWKS、authorize、token等端点由框架提供。
- 删除旧登录Controller、DTO、EmployeeAuthService/TokenService及Impl、自定义异常和旧Service测试；新增OAuth2ServerConfigTest。
- submission验签与权限规则不需改动。清理默认启用、无期限、本人归属限制保持。
- package及测试编译通过，JUnit未执行。临时HTTP验证四账号PKCE流程、JWT身份、公钥验签、错误PKCE/密码授权拒绝、code重用拒绝和logout；临时进程停止。
- 生成73请求inventory-oauth2-pkce-security Collection及原生OAuth手动Helper，保留本轮创建/撤回/删除及基线恢复方案；未执行完整业务集合。
- 测试用户/客户端/授权记录/密钥仍内存，仅开发环境，不声称已完成生产认证部署。旧模拟登录说明以下均为历史。

## 模拟认证步骤1～4完成（2026-11-13）

- EmployeeAuthServiceImpl查询固定账户并使用PasswordEncoder.matches检查密码；未知账户与密码错误统一401/INVALID_CREDENTIALS。
- Controller已注入Service；原501异常已移除。登录与JWT/JWKS只在dev/test profile加载。
- TokenService接口/Impl通过Spring Security NimbusJwtEncoder签发JWT，sub为员工ID，roles/storeIds取自账户。
- JWT包含issuer/audience/iat/exp/jti，默认15分钟；默认issuer http://localhost:8085、audience submission-service。
- JwtConfig每次启动生成一次内存RSA密钥；GET /oauth2/jwks仅发布公钥，与登录POST一起匿名放行。重启需重新登录，不用于正式认证或多实例共享。
- 新增EmployeeAuthServiceImplTest供用户手动运行，覆盖真实签名验签、错误凭证、篡改和公钥发布。
- mvn -DskipTests package通过（含测试编译，未运行JUnit）；临时HTTP及公钥验签验证四账号身份、15分钟有效期、篡改拒绝、401/400和私钥未暴露。
- 尚未接入submission或其他业务服务；无服务客户端认证和完整OAuth2/OIDC流程。
- 以下为历史阶段记录，其中501/无Impl等描述已被本节替代。

## 模拟认证第一步（2026-11-13）

- 用户不负责真实 auth，改为逐步搭建模拟服务；本次仅固定测试账号。
- 新增 EmployeeAccount、EmployeeRole、EmployeeAccountRepository 及 impl.MockEmployeeAccountRepository。
- dev/test profile 下加载四个只读内存账号：employee1001/1002 属于门店1，manager2001 属于门店1，manager2002 属于门店2。
- 共用公开的本地测试密码 TestOnly123!，启动时编码为 BCrypt 哈希；默认 profile 不加载账户及编码器 Bean。
- 登录入口仍501，不实现注册、密码比对、JWT/JWKS 或服务账号。

## 2026-11-13

- 用户要求新建认证服务，统一承载未来员工和服务身份认证；本次只搭建员工框架。
- 端口8085，Java21 / Spring Boot4.1.2，与现有服务保持一致。
- 员工登录 POST /api/auth/employees/login，username/password 输入校验，合法输入暂501。
- 创建 EmployeeAuthService 接口，无 Impl，无真实认证或 Token 签发。
- 引入 Spring Security，只有登录 POST 匿名放行，其余默认拒绝；无默认开发用户及 Session 认证。
- 未引入员工数据库、JWT密钥、服务账号或修改其他业务服务认证方式。
- 自动化测试由用户手动运行；本次仅执行跳过测试的构建和临时 HTTP 冒烟验证。
- 后续实现前确定账户来源及标准授权服务器方案；不自动提交、推送。
