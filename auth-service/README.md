# auth-service

Spring OAuth2/OIDC Authorization Server，端口8085。使用标准授权码+PKCE，保留四个开发测试用户，不再提供旧的POST /api/auth/employees/login。

## 启动

先在项目根目录运行 `docker compose up -d auth-mysql`。dev 使用 Docker MySQL 8.4 的 `127.0.0.1:3308/auth`，用户为 `auth`。连接密码由根目录 .env 中的 MYSQL_PASSWORD 提供，可通过 AUTH_MYSQL_PASSWORD 单独设置。AUTH_DB_URL 和 AUTH_DB_USER 可覆盖地址及用户名。

首次启动时 Auth 和 Approval 应共享环境变量 APPROVAL_CLIENT_SECRET 或项目根目录的 .env.approval 文件。此文件不提交到 Git。已有数据库中的客户端密钥不会随环境变量自动更新。

```powershell
mvn -f auth-service/pom.xml spring-boot:run "-Dspring-boot.run.profiles=dev"
```

在IDEA中先重新加载Maven，AuthApplication继续使用dev profile。授权服务器配置及固定测试账户只在dev/test加载。

## 测试用户

| username | employeeId | role | storeId |
| --- | --- | --- | --- |
| employee1001 | 1001 | EMPLOYEE | 1 |
| employee1002 | 1002 | EMPLOYEE | 1 |
| manager2001 | 2001 | MANAGER | 1 |
| manager2002 | 2002 | MANAGER | 2 |

首次初始化空的开发库时，以上四个账号的初始密码为 TestOnly123!，employee_accounts 仅保存 BCrypt 哈希。仅限本地开发。登录时从数据库查询账号，enabled 为 false 的账号不能登录。

## 标准端点

- GET /.well-known/openid-configuration：OIDC发现。
- GET /.well-known/oauth-authorization-server：OAuth2元数据。
- GET /oauth2/authorize：授权码请求。
- POST /oauth2/token：授权码+code_verifier换Token。
- GET /oauth2/jwks：公钥。
- GET /login、POST /login：带CSRF保护的登录页面和表单。
- GET /logout、POST /logout：带CSRF保护的本地登录会话注销。

标准Token响应使用access_token、token_type、expires_in、scope，以及openid对应的id_token。不再返回旧的accessToken/employeeId DTO。
访问业务API必须使用access_token，不能使用id_token。

## Postman客户端

client_id为inventory-postman，公开客户端，无client_secret，只启用authorization_code，强制PKCE。
Scopes：openid profile submission.access 或 openid profile approval.access。开发客户端免二次授权确认。
注册回调：

- https://oauth.pstmn.io/v1/callback
- https://oauth.pstmn.io/v1/browser-callback
- http://127.0.0.1:18086/callback（自动Runner专用，读取302，不实际请求回调）

approval-service 使用 client_secret_basic 和 Token Exchange。service_clients 保存服务身份及密钥哈希，service_client_scopes 保存 submission.pending.read、submission.approve、submission.reject。每次交换只申请一个权限。数据库中禁用客户端或删除对应权限会阻止后续换票。

## JWT与submission兼容

Access Token保留sub=员工ID、roles数组、storeIds数组，audience默认submission-service，issuer默认http://localhost:8085，有效期15分钟。
因此submission现有验证配置及本人/门店授权保持不变。配置仍可用AUTH_JWT_ISSUER和AUTH_JWT_AUDIENCE覆盖。
ID Token的受众是OAuth客户端，与业务Access Token不同。

## 状态与限制

dev 启动执行 schema.sql，使用 CREATE TABLE IF NOT EXISTS。auth_bootstrap 的版本记录保证初始化事务只执行一次。oauth2_registered_client 保存 Postman 注册，oauth2_authorization 保存授权码及令牌记录，oauth2_authorization_consent 保存授权同意。授权记录含敏感凭证，限制数据库和备份的访问。当前未自动清理过期记录。

本地签名私钥保存在用户目录的 .env.inventory-auth-signing.jwk，可用 AUTH_SIGNING_KEY_FILE 指定位置。妥善保管，勿上传。保留相同密钥、签发者和数据库时，重启后未过期的令牌仍可验证。浏览器登录会话仍在内存，重启后需重新登录。
logout只结束浏览器登录会话，不等于立即撤销已签发的JWT；不对业务数据库执行回滚。

## Postman

推荐导入Downloads里的inventory-oauth2-pkce-security.postman_collection.json，用Collection Runner顺序执行73个请求。
集合自动处理四账号登录表单、CSRF、PKCE、授权码交换、会话注销，再执行既有业务权限和本轮数据清理测试。
旧的模拟登录Collection不再适用。另有inventory-oauth2-interactive.postman_collection.json供手动Get New Access Token体验标准流程。

## 验证

在项目根目录运行 `mvn -f auth-service/pom.xml test`。test 使用独立 H2 内存库，测试覆盖 JDBC 账号、客户端、权限和授权声明读写，不连接开发 MySQL。
