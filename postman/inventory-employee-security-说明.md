# 员工权限 Postman Collection

导入 `inventory-employee-security-state-preserving.postman_collection.json`。

## 启动与运行

1. 启动本项目的 MySQL 容器。
2. 启动 auth 的 dev 环境：

   ```powershell
   mvn -f auth-service/pom.xml spring-boot:run "-Dspring-boot.run.profiles=dev"
   ```

3. 启动 submission-service：

   ```powershell
   mvn -f adjustment-submission-service/pom.xml spring-boot:run
   ```

4. 在当前版本的 Postman 桌面版 Import 集合。使用 Collection Runner，保持41个请求的默认顺序，Iterations设为1。不需要Environment。
5. 测试期间不要同时操作这两个员工的业务数据。页面上的状态变更和后台并发处理都会影响快照比较。

默认authUrl为http://localhost:8085，subUrl为http://localhost:8081，可在Collection Variables修改。expectedIssuer、expectedAudience应与auth配置一致。
测试密码为TestOnly123!，四个固定账号都将登录。库存的跨门店拒绝在下游调用之前完成，本集合无需启动inventory-service。

## 保持状态不变的方式

- 不创建申请，不执行成功撤回，不标记通知已读，不执行成功审批或删除。
- 业务请求主要是GET。负向写请求仅发送空提交Body或非法UUID，按当前代码会在写入前拒绝。
- 两位员工的申请和通知在运行前后读取全部分页，并比较内容和总数；未读数量也前后比较。
- 只在运行范围的pm.variables保存Token及快照，不修改Collection、Environment或Global持久变量；最后显式清理临时变量。运行中断时临时变量也不会持久化到集合。
- 关闭请求的Cookie处理，不依赖已有登录Cookie。登录本身不更新员工数据库；JWT为无Session签发。
- 对比的是员工业务数据；请求仍会正常产生服务器访问日志、Token签发和公钥缓存活动，不代表进程与基础设施完全无变化。

## 覆盖范围

四账号登录与身份字段、JWKS无私钥、错误凭证、无Token/格式错误/篡改Token、员工列表及筛选、伪造employeeId无法换身份、经理访问员工API被拒绝、待审及审批接口拒绝、跨门店库存拒绝、测试清理拒绝、非法输入、前后数据快照。

员工1001的本人详情及员工1002的他人详情只在已有申请时测试；没有数据时明确SKIPPED，不会为了测试创建记录。跳过原因可在Postman Console查看。

本集合不覆盖成功提交/撤回/标记已读，也不宣称覆盖所有状态转换。纯JWT解码不是验签；这里还会把Token送到submission验证实际签名，篡改Token应返回401。
过期Token、错误issuer/audience等由代码中的JWT测试覆盖，本集合不等待15分钟或伪造auth私钥签名。

## 结果

预期成功响应、400、401、403、404都有对应断言；负向测试得到这些状态是通过，并非请求失败。请求发送失败或500不是预期结果。

若前后快照不同，先检查是否有其他客户端或后台任务同时修改数据。出现失败时不要执行手工补偿删除，本集合本身没有成功写入路径。

生成时已校验JSON、41个请求的写入安全限制和脚本语法。当前本机8081/8085未启动，因此未实际执行整套HTTP测试。
