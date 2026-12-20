# 03 · K8s 与 kubectl 命令及 YAML 精读

> **定位**：Kubernetes（含 K3s）日常高频 `kubectl` 命令按用途分组拆解，以及 `Deployment + Service` 典型 YAML 逐行精读。
> **返回总览**：[00 · 命令与配置速查总索引](./00·总索引.md) ｜ **关联实战**：[虚拟机 / Docker / K8s 全链路实战复盘](../服务架构/虚拟机DockerK8s实战复盘.md)

---

## 目录

- [一、kubectl 命令详解（`-x` 逐个拆）](#k8s-1)
  - [1.1 查询（get / describe / logs）](#k8s-1-1)
  - [1.2 部署操作（apply / delete / scale / exec）](#k8s-1-2)
  - [1.3 发布与回滚（set / rollout）](#k8s-1-3)
  - [1.4 节点与污点（taint）](#k8s-1-4)
  - [1.5 学习与自查工具（explain / context）](#k8s-1-5)
  - [1.6 K3s 特有命令](#k8s-1-6)
- [二、Deployment + Service YAML 逐行精读](#k8s-2)
  - [2.1 Deployment 部分逐行](#k8s-2-1)
  - [2.2 Service 部分逐行](#k8s-2-2)
  - [2.3 部署与状态核对命令](#k8s-2-3)
- [三、除了 Deployment 和 Service，企业还常写哪些 K8s YAML？](#k8s-3)
  - [3.1 企业高频 K8s 资源全景表](#k8s-3-1)
  - [3.2 五大高频资源最小可运行模板（逐行注释）](#k8s-3-2)
  - [3.3 Deployment 内部“生产必配增强项”](#k8s-3-3)

---

<a id="k8s-1"></a>
## 一、kubectl 命令详解（`-x` 逐个拆）

> **贯穿所有命令的记忆法**：`get` = 查询、`describe` = 详情、`logs` = 日志、`exec` = 进入执行、`apply -f` = 按文件部署、`delete` = 删除。
> 高频通用 flag：`-o`（输出格式）、`-n`（命名空间）、`-w`（watch 持续观察）、`-f`（文件）、`-l`（标签筛选）、`-A`（全部命名空间）。

<a id="k8s-1-1"></a>
### 1.1 查询（get / describe / logs）

```bash
kubectl get nodes                        # 集群节点
kubectl get pods                         # 默认命名空间的 Pod
kubectl get pods -n kube-system          # -n namespace：指定命名空间（kube-system 是 K8s 自己的）
kubectl get pods -A                      # -A all namespaces：所有命名空间
kubectl get pods -o wide                 # -o output=wide：多列详细（含 Pod 的 IP、所在节点）
kubectl get pods -w                      # -w watch：持续刷新观察（Ctrl+C 退出）
kubectl get pods --show-labels           # 看 Pod 的标签（排查 selector 用）
kubectl get pods -l app=research-agent   # -l label：按标签筛选
kubectl get all                          # 当前命名空间几乎全部资源
kubectl get svc / endpoints / deployment / rs   # 其他资源
kubectl get <资源> -o yaml               # 资源当前完整配置（YAML 输出）
kubectl get <资源> -o jsonpath='{.spec.template.spec.containers[0].image}'
#   -o jsonpath：只取某个字段（写脚本/判断用）

kubectl describe pod <名字>              # 详细信息 + 事件（排障第一命令）
kubectl describe pod <名字> | grep -A 10 Events   # 只看事件（-A 10 = 后面 10 行）
kubectl describe node                    # 节点状态/污点/压力条件
kubectl describe svc <名字>              # Service 的 selector / 端口

kubectl logs <pod>                       # Pod 日志
kubectl logs -l app=xxx                  # 按标签取全部 Pod 日志（logs deployment 只随机挑 1 个）
kubectl logs -f <pod>                    # 实时跟踪
kubectl logs --tail=50 <pod>             # 末尾 50 行
kubectl logs <pod> <容器名>               # 多容器 Pod 指定容器
```

<a id="k8s-1-2"></a>
### 1.2 部署操作（apply / delete / scale / exec）

```bash
kubectl apply -f 文件.yaml               # 声明式创建/更新（幂等，可反复执行）
kubectl apply -f 目录/                   # 应用目录下所有 yaml
kubectl delete -f 文件.yaml              # 按文件删（连带删除它创建的资源）
kubectl delete deployment <名字>          # 删 Deployment（级联删它管的 Pod）
kubectl delete pod <名字>                # 删单个 Pod（Deployment 会自动重建 = 自愈演示）
kubectl delete pod --all                 # 当前命名空间全删
kubectl scale deployment <名字> --replicas=3   # 改副本数（扩容/缩容）
kubectl exec -it <pod> -- bash           # 进 Pod 终端（-- 后面是容器内命令）
kubectl exec <pod> -- curl localhost:8080 # 在 Pod 内执行单条命令
```

<a id="k8s-1-3"></a>
### 1.3 发布与回滚（set / rollout）

```bash
kubectl set image deployment/xxx 容器名=新镜像   # 换镜像 = 触发滚动更新
kubectl rollout status deployment/xxx            # 看滚动进度（等完成）
kubectl rollout history deployment/xxx           # 版本历史（revision 列表）
kubectl rollout undo deployment/xxx              # 回滚到上一个版本
kubectl rollout undo deployment/xxx --to-revision=4   # 回滚到指定 revision
kubectl rollout restart deployment/xxx           # 原地重启（换不了代码，只重拉容器）
```

<a id="k8s-1-4"></a>
### 1.4 节点与污点（taint）

```bash
kubectl get nodes -o wide
kubectl describe node <名字> | grep -A 4 Conditions   # 看压力条件
kubectl get node -o custom-columns=NAME:.metadata.name,TAINTS:.spec.taints  # 看污点
kubectl taint nodes <node> node.kubernetes.io/disk-pressure:NoSchedule-     # 删污点（结尾减号 -）
#   污点三大类（遇到再查即可）：
#   NoSchedule = 不让新 Pod 上来
#   NoExecute  = 连在跑的也赶走
#   PreferNoSchedule = 尽量不调度
```

<a id="k8s-1-5"></a>
### 1.5 学习与自查工具（explain / context）

```bash
kubectl explain deployment.spec.replicas   # 官方字段解释（写 YAML 万能词典）
kubectl explain pod.spec.containers
kubectl api-resources | grep deploy        # 查资源类型的 apiVersion / KIND
kubectl config current-context             # 当前用的哪个集群（多集群时确认）
```

<a id="k8s-1-6"></a>
### 1.6 K3s 特有命令

```bash
kubectl = k3s kubectl                               # K3s 自带 kubectl 的等价写法
sudo k3s kubectl get nodes                          # 权限没配好时用 sudo 前缀
sudo k3s ctr -n k8s.io images ls                    # 看 containerd（k8s.io 命名空间）里的镜像
sudo k3s ctr -n k8s.io images import 镜像.tar        # 导入镜像（kubelet 只看 k8s.io！）
sudo cat /var/lib/rancher/k3s/server/node-token     # 拿集群 token（节点加入用）
```

---

<a id="k8s-2"></a>
## 二、Deployment + Service YAML 逐行精读

> **记忆锚点**：**Deployment 管“生”（Pod 数量与版本），Service 管“通”（把请求转到活着的 Pod）**。二者通过 `app: research-agent` 这个 label 握手，互不直接引用对方的名称——这就是 K8s 的解耦设计。

<a id="k8s-2-1"></a>
### 2.1 Deployment 部分逐行

```yaml
apiVersion: apps/v1                    # API 分组与版本：apps 组 v1 版（Deployment 的家）
kind: Deployment                       # 资源类型：Deployment（管无状态应用）
metadata:                              # 元数据段（描述"这个资源是谁"）
  name: research-agent                 # 资源名字（kubectl get deployment research-agent）
spec:                                  # 期望状态（描述"想要什么"，K8s 负责达成）
  replicas: 2                          # 期望永远保持 2 个 Pod（声明式核心）
  selector:                            # 选择器（Deployment 靠它"认领"自己的 Pod）
    matchLabels:                       # 匹配规则：Pod 必须带以下标签才归它管
      app: research-agent              # 标签键值（门牌号）
  template:                            # Pod 模板（要创建的 Pod 长什么样）
    metadata:                          # Pod 的元数据
      labels:                          # Pod 的标签（挂门牌，selector 认的就是它）
        app: research-agent            # 必须与 selector.matchLabels 完全一致，否则 apply 报错
    spec:                              # Pod 自己的期望状态（注意缩进位置变了）
      containers:                      # Pod 内容器列表
        - name: research-agent         # 容器名（同 Pod 内唯一；日志 kubectl logs 用它）
          image: research-agent:1.1    # 用哪个镜像（滚动更新改的就是这行）
          ports:                       # 端口声明数组
            - containerPort: 8080      # 容器内应用监听的端口（纯声明，不映射）
```

<a id="k8s-2-2"></a>
### 2.2 Service 部分逐行

```yaml
---
apiVersion: v1                         # Service 属于核心 v1 组（不用带分组名）
kind: Service                          # 资源类型：Service（给 Pod 稳定的访问入口）
metadata:
  name: research-agent-svc             # Service 名字（集群内域名 = 这个名字）
spec:
  type: NodePort                       # 暴露方式：NodePort = 每个节点开个对外端口
  selector:                            # 转发目标：挑带以下标签的 Pod
    app: research-agent                # 与 Deployment 的 Pod 标签一致 → 流量转发给它
  ports:                               # 端口定义
    - port: 8080                       # Service 自己的端口（集群内部访问 10.43.x.x:8080）
      targetPort: 8080                 # 转发到 Pod 容器的哪个端口（对应 containerPort）
      nodePort: 30081                  # 节点对外端口（外部访问 节点IP:30081）
```

<a id="k8s-2-3"></a>
### 2.3 部署与状态核对命令

```bash
kubectl apply -f research-agent.yaml          # 提交期望状态（幂等，跑两次结果一样）
kubectl get pods                              # 查询：是否达到 2 个 Running
kubectl get svc research-agent-svc            # 查询：Service 是否生成
kubectl get endpoints research-agent-svc      # 关键！Service 实际转发给哪些 Pod IP
kubectl describe pod <名字>                   # 出问题时的病历本（Events 写原因）
kubectl logs deployment/research-agent        # 看日志（多 Pod 随机挑 1 个；想全看加 -l）

# 状态 vs 期望核对
kubectl get deployment research-agent -o jsonpath='{.status.replicas}'
kubectl get svc research-agent-svc -o jsonpath='{.spec.selector}'
kubectl get pods --show-labels                # 两边 label 对不上 = Service 白转发
```

---

<a id="k8s-3"></a>
## 三、除了 Deployment 和 Service，企业还常写哪些 K8s YAML？

> K8s 里**所有东西都是 YAML 资源对象**（通过 `kind` 字段区分）。可以在同一个 YAML 文件里用 `---` 分隔写多个资源，也可以按类型拆成不同文件（最终通过 Helm 模板统一管理）。

<a id="k8s-3-1"></a>
### 3.1 企业高频 K8s 资源全景表

| 资源 `kind` | 一句话作用 | 前端 / Docker 类比 | 什么时候用 |
|---|---|---|---|
| **Ingress** | 七层（HTTP/HTTPS）域名与路径路由大门 | Nginx 反向代理规则 | 外部通过域名（如 `api.xxx.com/api`）访问集群内多个 Service |
| **ConfigMap** | 存放非敏感配置（环境变量或配置文件） | `.env` / `application-prod.yml` | 改配置不用重新打 Docker 镜像 |
| **Secret** | 存放敏感凭据（数据库密码、API Key、HTTPS 证书） | 加密的 `.env.secret` | 注入密码/密钥，避免明文写死在 Deployment 里 |
| **HPA** (`HorizontalPodAutoscaler`) | 按 CPU/内存/QPS 自动扩缩 Pod 副本数 | 云弹性伸缩 | 大促/流量高峰自动从 2 副本扩到 10 副本，低峰自动缩回 |
| **PVC** (`PersistentVolumeClaim`) | 持久化存储磁盘申请单 | Docker 命名卷 `volumes` | 给数据库、Nacos、文件上传目录挂持久化硬盘 |
| **StatefulSet** | 有状态应用编排（固定 Pod 名称与独立磁盘） | 带固定编号的集群节点 | 部署 MySQL / PostgreSQL / Redis / Kafka 集群 |
| **CronJob** | 集群级定时任务 | Linux `crontab` / XXL-Job | 每天凌晨跑对账、清日志、数据库定时备份 |

<a id="k8s-3-2"></a>
### 3.2 五大高频资源最小可运行模板（逐行注释）

#### ① Ingress（域名路由网关）
```yaml
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: research-agent-ingress
spec:
  rules:
    - host: api.research.local              # 匹配的域名
      http:
        paths:
          - path: /api                      # 路径前缀
            pathType: Prefix
            backend:
              service:
                name: research-agent-svc    # 转发到哪个 Service（按名字，不写 IP）
                port:
                  number: 8080
```

#### ② ConfigMap（普通配置）+ ③ Secret（敏感凭据）
```yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: research-agent-config
data:                                       # 明文键值对，可作为环境变量或文件挂载进 Pod
  SPRING_PROFILES_ACTIVE: "prod"
  LOG_LEVEL: "INFO"
---
apiVersion: v1
kind: Secret
metadata:
  name: research-agent-secret
type: Opaque                                # 通用键值对类型（HTTPS 证书用 kubernetes.io/tls）
stringData:                                 # stringData 写明文，apply 时 K8s 自动转 Base64
  DB_PASSWORD: "your-strong-password"
  OPENAI_API_KEY: "sk-xxxxxx"
```

#### ④ HPA（自动弹性扩缩容）
```yaml
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: research-agent-hpa
spec:
  scaleTargetRef:                           # 盯住哪个 Deployment
    apiVersion: apps/v1
    kind: Deployment
    name: research-agent
  minReplicas: 2                            # 最少保底 2 个副本
  maxReplicas: 10                           # 流量暴涨最多扩到 10 个副本
  metrics:
    - type: Resource
      resource:
        name: cpu
        target:
          type: Utilization
          averageUtilization: 70            # 平均 CPU 超过 70% 自动扩容，回落后自动缩容
```

#### ⑤ PVC（持久化硬盘申请单）
```yaml
apiVersion: v1
kind: PersistentVolumeClaim
metadata:
  name: pg-data-pvc
spec:
  accessModes:
    - ReadWriteOnce                         # 单节点读写（数据库最常用）
  resources:
    requests:
      storage: 20Gi                         # 申请 20GB 持久化磁盘（Pod 重建数据不丢）
```

<a id="k8s-3-3"></a>
### 3.3 Deployment 内部“生产必配增强项”

前面第 2.1 节的 Deployment 是学习最小版；真实企业上线时，通常会在 `containers` 里再补上 3 个必配段：

```yaml
containers:
  - name: research-agent
    image: research-agent:1.1
    # ① 一键把 ConfigMap 和 Secret 全部注入为容器环境变量
    envFrom:
      - configMapRef:
          name: research-agent-config
      - secretRef:
          name: research-agent-secret
    # ② 资源限额（⚠️ 生产必配！防止单服务内存泄漏把整台节点拖死，也是 HPA 生效的前提）
    resources:
      requests:                             # 调度门槛：节点至少剩这些资源才放进来
        cpu: "250m"                         # 0.25 核
        memory: "512Mi"
      limits:                               # 硬上限：内存超了直接 OOMKilled 重启
        cpu: "1000m"                        # 1 核
        memory: "1Gi"
    # ③ 健康探针（直接对接 Spring Boot Actuator，见 L7 课程）
    readinessProbe:                         # 就绪探针：没通过前，Service 绝不把流量转给它（零停机发版核心）
      httpGet:
        path: /actuator/health/readiness
        port: 8080
      initialDelaySeconds: 15
      periodSeconds: 10
    livenessProbe:                          # 存活探针：连续失败就认为进程卡死/死锁，K8s 自动重启容器
      httpGet:
        path: /actuator/health/liveness
        port: 8080
      initialDelaySeconds: 30
      periodSeconds: 15
```
