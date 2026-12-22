# 带清理的员工权限测试

清理现在默认启用且没有截止时间，不需要再设置任何启用或到期环境变量。

1. 启动MySQL。
2. 启动auth：mvn -f auth-service/pom.xml spring-boot:run "-Dspring-boot.run.profiles=dev"
3. 启动submission：mvn -f adjustment-submission-service/pom.xml spring-boot:run
4. Import inventory-employee-security-with-cleanup.postman_collection.json，按默认顺序运行全部54个请求，Iterations=1。

如果旧IDEA运行配置、终端或.env中仍有TEST_DATA_CLEANUP_ENABLED=false，请移除或改为true后重启submission。旧TEST_DATA_CLEANUP_EXPIRES_AT不再生效。

GET /api/test-data/adjustment-requests 预检成功204。
DELETE /api/test-data/adjustment-requests/{requestId} 删除成功204。
两者仍要求员工Token；只能删除本人的申请。无额外密钥。可通过TEST_DATA_CLEANUP_ENABLED=false显式关闭。

Collection先保存完整分页基线，只创建、撤回并删除本轮记录，不改已有通知，最终比较业务数据及未读数量。Token及新建ID只存运行临时变量。
断言失败后继续执行清理步骤。运行被中断或服务异常仍可能留下记录，此时从创建响应取requestId，使用创建员工的Token重试DELETE。不要删除基线记录。
业务记录恢复不代表访问日志、缓存或内部计数器完全不变。测试期间避免其他请求修改这两个员工的数据。

代码及测试编译通过；本次未实际运行Postman或删除数据。
