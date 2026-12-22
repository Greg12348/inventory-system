# OAuth2 + PKCE Postman测试

推荐导入 inventory-oauth2-pkce-security.postman_collection.json。旧的模拟登录Collection不再适用。

## 运行

1. 启动MySQL。
2. 重新加载IDEA Maven依赖，或者终端启动auth：

   mvn -f auth-service/pom.xml spring-boot:run "-Dspring-boot.run.profiles=dev"

3. 启动submission：

   mvn -f adjustment-submission-service/pom.xml spring-boot:run

4. 在当前Postman桌面版Import新版集合，Collection Runner保留73请求默认顺序，Iterations=1。
5. OAuth请求已设置不跟随重定向并启用Cookie；保留这些设置。不要手动打开回调地址，不需要在18086启动服务器。
6. 本集合使用Web Crypto和async脚本，建议使用当前Postman桌面版。不要通过旧Collection获取Token。

默认authUrl=http://localhost:8085，subUrl=http://localhost:8081。clientId=inventory-postman，无client_secret。
四个账号及测试密码不变，均为TestOnly123!。

## 自动授权流程

每个账号依次执行：GET登录页取CSRF -> POST登录 -> GET授权端点附S256 PKCE -> 读取302授权码和匹配state -> POST token端点交换 -> GET/POST logout结束该浏览器会话。
密码只交给认证服务器的登录表单，不使用OAuth password grant或原自定义JSON登录接口。
Cookie由Postman自动管理以支持CSRF登录；每个用户获取Token后会注销会话。请不要混用你自己的浏览器登录会话。
所有Token、PKCE参数和快照只放运行临时变量，不修改持久集合/环境变量。Postman响应历史仍可能保存Token，请勿把响应历史分享出去。

## 业务状态恢复

清理默认开启且无期限，但仍要求员工Token并限制本人归属。
预检清理可用性后，保存两位员工申请、通知全部分页及未读数量基线；只创建本轮申请，验证越权、撤回、删除及重复操作，再比较前后基线。
不标记已有通知已读，不修改或删除原有申请。无现成数据的详情案例明确跳过。
不要中途停止Runner；若发生异常，保留创建响应requestId，使用创建员工Token重试清理。auth或submission中断、Token过期等情况下无法保证自动恢复。
测试期间不要并发修改两个测试员工的数据。恢复的是员工业务记录，不包括日志、缓存、认证授权记录和内部计数器。

## 可选：Postman原生OAuth界面

inventory-oauth2-interactive.postman_collection.json提供手动示例。
打开文件夹Authorization -> Get New Access Token，使用Authorization Code With PKCE、S256，登录后Use Token。
Auth URL=http://localhost:8085/oauth2/authorize
Token URL=http://localhost:8085/oauth2/token
Client ID=inventory-postman
Callback URL=https://oauth.pstmn.io/v1/callback
Scope=openid profile submission.access
无需Client Secret。调用submission使用access_token，不要使用id_token。

## 验证范围

代码和测试编译通过。四账号的真实HTTP授权流程、身份、公钥验签、错误PKCE及授权码重放拒绝已检查；73请求Collection的JSON和全部脚本语法已检查。
尚未在Postman客户端执行完整业务集合，未操作实际业务数据。
