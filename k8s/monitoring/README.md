# 本地 Grafana

独立告警页面、规则加载命令和排障步骤见 [Alertmanager 告警记录](../../ALERTMANAGER.md)。

Jaeger 访问方式、Java Agent 注入命令和服务搜索排障见 [分布式追踪阶段总结](../../TRACING.md)。

面板含义、PromQL、批量测试结果与排障过程见 [Grafana 阶段总结与问题记录](../../GRAFANA.md)。

使用 Docker Desktop 的 monitoring 命名空间。Grafana 和 Prometheus 由同一个 Helm Release 管理。Grafana 通过 ClusterIP 访问 Prometheus，不需要在本机转发 Prometheus 端口。

## 打开面板

若本机 3000 端口没有转发，在 PowerShell 中运行以下命令，保持窗口打开。按 Ctrl+C 可停止该窗口启动的转发。

~~~powershell
kubectl --context docker-desktop -n monitoring port-forward --address 127.0.0.1 service/monitoring-grafana 3000:80
~~~

访问 [Inventory 微服务监控](http://127.0.0.1:3000/d/inventory-overview)，用户名为 admin。以下命令将初始密码复制到 Windows 剪贴板，登录后可清空剪贴板。手动修改密码后以新密码为准。

~~~powershell
$encoded = kubectl --context docker-desktop -n monitoring get secret monitoring-grafana -o jsonpath='{.data.admin-password}'
[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded)) | Set-Clipboard
~~~

默认查看最近一小时，按服务和 Pod 筛选。采集成功只表示 Prometheus 能读取目标。没有请求增量时百分位和平均耗时可能没有数据。审批量只适用于 Approval，Kafka 客户端指标只适用于已创建相应客户端的实例。Lag 无有效读数时不要当成零积压。

## 安装或更新

从项目根目录执行。需已创建 monitoring 命名空间并添加 prometheus-community 仓库，详见 [Prometheus 部署记录](../../PROMETHEUS.md)。在 Helm 部署前先创建面板 ConfigMap。

~~~powershell
# Windows PowerShell 需要同时设置管道的读写编码，避免中文标题被替换为问号。
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
kubectl --context docker-desktop -n monitoring create configmap inventory-grafana-dashboard --from-file=k8s/monitoring/inventory.json --dry-run=client -o yaml | kubectl --context docker-desktop -n monitoring apply -f -
helm upgrade --install monitoring prometheus-community/kube-prometheus-stack --kube-context docker-desktop --namespace monitoring --version 96.3.0 -f k8s/monitoring/prometheus-values.yaml --wait --timeout 12m
~~~

只修改面板时，编辑 inventory.json，设置上述 UTF-8 编码并执行 kubectl 命令即可。Kubernetes 更新挂载文件后 Grafana 每 30 秒检查一次。面板定义以仓库为准，Grafana 的本地设置和用户数据保存在独立的 1 GiB 持久卷中。
