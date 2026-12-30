# 05 · HTTPS 握手、CA 证书信任链与生产 TLS 实战

> **定位**：HTTP 网络专题第五课——彻底破除加密算法迷雾，用通俗视角讲透 **对称加密 + 非对称加密 + 哈希数字签名** 三件套的分工、**CA 证书信任链如何 100% 防中间人攻击（MITM）**、**TLS 1.2（2-RTT）vs TLS 1.3（1-RTT + ECDHE 前向安全）** 核心演进，以及生产 Nginx **TLS 卸载、SNI、HSTS、证书续期与自签证书排障**，并用 PowerShell 原生 `SslStream` 亲手验一次真实公网 HTTPS 证书与密码套件。
> **状态**：⬜ 未学习（讲义已按 v1.8.0 就绪，待逐课精读）
> **返回总纲**：[00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ **上一课**：[04B · WebSocket 原理与高可靠不丢消息实战](./04B·WebSocket原理与高可靠不丢消息实战.md) ｜ **下一课**：[06 · 从 URL 到响应全链路解剖](./06·从URL到响应.md) ｜ **关联进阶与速查**：[A1 · 安全认证与鉴权](../高级后端进阶/A1·安全认证与鉴权实战.md) / [16 · Nginx 命令与配置精读](../开发速查手册/16·Nginx命令与配置精读.md)

---

## 目录

- [一、先建心智（明文 HTTP 的三大死穴 → HTTPS 加密铁三角分工）](#http5-1)
- [二、HTTPS 底层原理与握手深挖](#http5-2)
  - [2.1 对称加密 vs 非对称加密 vs 哈希数字签名：为什么三者缺一不可？](#http5-2-1)
  - [2.2 CA 证书信任链：怎么 100% 防住中间人攻击（MITM）？](#http5-2-2)
  - [2.3 TLS 1.2（2-RTT）vs TLS 1.3（1-RTT + 前向安全 ECDHE）握手时序图](#http5-2-3)
  - [2.4 生产必备四概念：Nginx TLS 卸载、SNI、HSTS 与 mTLS 双向认证](#http5-2-4)
- [三、最小代码示例（生产 Nginx HTTPS 443 标准配置骨架）](#http5-3)
- [四、本机真机实测与完整四件套演练（零依赖 PowerShell `SslStream` + `curl.exe -v` 透视真实 HTTPS 握手）](#http5-4)
- [五、HTTPS 与证书运维 ⚠️ 生产避坑红线（正反实例对照）](#http5-5)
- [六、面试必答验收清单](#http5-6)
- [七、涉及文件索引](#http5-7)
- [八、常见疑问与问答记录（Q&A）](#http5-8)

<details>
<summary>📖 <strong>本篇高频术语速查（点击展开，忘词 1 秒复查：TLS / CA / MITM / ECDHE / PFS / ALPN / SNI / HSTS 等）</strong></summary>

| 术语 / 简写 | 英文全称 | 一句大白话记住它 |
|---|---|---|
| **`TLS` / `SSL`** | Transport Layer Security / Secure Sockets Layer | 给 HTTP 套加密保护壳的协议（老版本叫 SSL，现已全线淘汰，现代全用 TLS 1.2 / 1.3） |
| **`CA`** | Certificate Authority（数字证书颁发机构） | 全球公认的“数字公证处”（如 DigiCert、GlobalSign、Let's Encrypt），用私钥给正规网站公钥盖章担保 |
| **`MITM`** | Man-in-the-Middle Attack（中间人攻击） | 黑客潜伏在路由器/咖啡馆 Wi-Fi 中间冒充银行服务器，偷换公钥窃听并篡改通信 |
| **`ECDHE` & `PFS`** | Elliptic Curve Diffie-Hellman Ephemeral / Perfect Forward Secrecy | 每次握手临时生成一对一次性的密钥协商会话钥匙；**前向安全（PFS）**保证就算明年私钥泄露，黑客也解不开今天录下的历史流量 |
| **`ALPN`** | Application-Layer Protocol Negotiation | 在 TLS 握手时顺带商量好上层用 `http/1.1` 还是 `h2`（HTTP/2），省掉额外一次协议升级往返 |
| **`SNI`** | Server Name Indication（服务器名称指示） | 握手第一步明文告诉 Nginx “我要访问哪个域名”，让 1 个公网 IP 可以托管上百张不同域名的 HTTPS 证书 |
| **`HSTS`** | HTTP Strict Transport Security | 响应头命令浏览器：“未来一年内访问我强制直接走 HTTPS，哪怕用户输入 `http://` 也别发明文！” |
| **`mTLS`** | Mutual TLS（双向 TLS 认证） | 不只客户端验服务端证书，服务端也要验客户端证书（银行网关、云原生 Service Mesh 零信任常用） |

> 完整 100+ 全站术语按字母/领域查：[18 · 后端高频术语与英文简写速查词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

</details>

---

<a id="http5-1"></a>
## 一、先建心智（明文 HTTP 的三大死穴 → HTTPS 加密铁三角分工）

**HTTPS（HTTP Secure）是什么**：它不是一门全新语言，而是 **“HTTP + TLS（Transport Layer Security，安全传输层）加密隧道”**——在 TCP 三次握手和 HTTP 报文之间夹了一层高强度防弹衣。

为什么生产环境绝不能用明文 `http://`？因为公网数据包要经过 Wi-Fi 路由器、运营商基站等几十跳中转节点，明文 HTTP 有三大死穴：
1. **窃听风险**：你的登录密码、JWT Token（`Authorization: Bearer ...`）在中间节点直接肉眼可读；
2. **篡改风险**：运营商或黑客半路往网页里强插广告 JS、甚至把转账收款账号偷偷改掉；
3. **冒充风险**：钓鱼热点伪装成你的业务域名骗取账号。

---

<a id="http5-2"></a>
## 二、HTTPS 底层原理与握手深挖

<a id="http5-2-1"></a>
### 2.1 对称加密 vs 非对称加密 vs 哈希数字签名：为什么三者缺一不可？

| 加密工具 | 代表算法 | 优点 | 致命短板 | 在 HTTPS 里的精确分工 |
|---|---|---|---|---|
| **对称加密**（收发共用同一把钥匙） | `AES-128-GCM` / `AES-256-GCM` / `ChaCha20` | **极快**（CPU 硬件指令加速，适合几 GB 视频和海量 API） | **钥匙怎么安全交给对方是死结**（明文发钥匙会被直接截走） | **握手完成后，全程业务数据加解密全靠它！** |
| **非对称加密 / 密钥交换**（公钥公开、私钥严守） | `RSA` / `ECDSA` / **`ECDHE`** | 公钥随便发不怕被看，只有私钥能解或签 | 计算**慢 100~1000 倍**，扛不住业务正文加解密 | **只在握手阶段出场：验证身份 + 安全协商出对称会话密钥！** |
| **哈希摘要 + 数字签名** | `SHA-256` + CA 私钥签名 | 数据改 1 个比特指纹就彻底面目全非；无法伪造 CA 签名 | 单向不可逆，不能用于加密还原原文 | **防篡改 + 给网站证书盖防伪公章，彻底杀死中间人攻击！** |

> **一句话秒懂分工**：**非对称 + CA 证书只干一件事——验明正身并安全商量出一把一次性对称钥匙；接下来海量 HTTP 报文全走飞快的对称加密！**

---

<a id="http5-2-2"></a>
### 2.2 CA 证书信任链：怎么 100% 防住中间人攻击（MITM）？

如果服务器只是裸发一把“我的公钥”给浏览器，黑客可以在半路把服务器的公钥换成**黑客自己的公钥**（中间人攻击 MITM），浏览器根本分辨不出真假！

**解决方案 = 引入权威公证处 CA（Certificate Authority）签发数字证书**：

```mermaid
flowchart TB
    subgraph ISSUE["阶段一：网站上线前向 CA 申请证书"]
        S["站点服务器\n准备：域名 baidu.com + 站点公钥"] -->|"提交域名所有权证明"| CA["受信任 CA（如 GlobalSign / Let's Encrypt）\n① 计算 (域名+公钥+有效期) 的 SHA-256 指纹\n② 用 CA 自己的【绝密私钥】对指纹加密 = 数字签名\n③ 打包颁发「数字证书」"]
    end

    subgraph VERIFY["阶段二：用户浏览器握手时 100% 防伪验签"]
        B["浏览器收到服务器发来的证书"] --> C1["① 顺着证书链向上找签发它的中间 CA → 根 CA\n（根 CA 证书早在出厂时预装在 Windows/macOS/Chrome 信任库里！）"]
        C1 --> C2["② 用系统内置 CA 的【公钥】解开证书上的数字签名\n得到「CA 当年签下的原始指纹 H1」"]
        C2 --> C3["③ 浏览器自己对证书内容（域名+公钥）重算一次 SHA-256 = H2\n同时核对：域名匹配? 在有效期内? 未被吊销?"]
        C3 --> OK{"H1 == H2 ?"}
        OK -->|"✅ 完全相等"| PASS["验证通过！确信这把公钥 100% 属于真网站\n（黑客没有 CA 私钥，绝不可能伪造出合法签名！）"]
        OK -->|"❌ 不等 / 不受信任 CA"| BLOCK["浏览器立刻弹大红屏警告\nNET::ERR_CERT_AUTHORITY_INVALID 拦截访问！"]
    end

    CA -.->|"配置在 Nginx ssl_certificate"| B

    style PASS fill:#d3f9d8,stroke:#2b8a3e,stroke-width:2px
    style BLOCK fill:#ffe3e3,stroke:#e03131,stroke-width:2px
```

> **顺手解惑两个开发常见现象**：
> 1. **为什么访问本地 `http://localhost:8080` 浏览器不报警？** `localhost` / `127.0.0.1` 数据只在自己电脑网卡回环跑，不经过公网，开发期允许明文 HTTP；
> 2. **为什么公司内网自签证书（Self-Signed）浏览器会弹红屏警告？** 不是它没加密，而是**没人替它担保**（签发者是你自己而不是系统信任列表里的权威 CA），把内网私有根 CA 导入电脑/JVM 信任库 `cacerts` 后警告即消除。

---

<a id="http5-2-3"></a>
### 2.3 TLS 1.2（2-RTT）vs TLS 1.3（1-RTT + 前向安全 ECDHE）握手时序图

**TLS 1.3** 是现代互联网绝对主流，它把老版 TLS 1.2 的 **2 个 RTT（往返耗时）直接砍半压缩到 1 个 RTT**，并彻底砍掉了不具前向安全的静态 RSA 密钥交换：

```mermaid
sequenceDiagram
    autonumber
    participant C as 客户端 (浏览器 / curl)
    participant S as 服务端 (Nginx 443)

    Note over C,S: === 经典 TLS 1.2（需 2 个 RTT 才能发业务 HTTP）===
    C->>S: ① ClientHello（TLS 1.2 + 支持的加密套件 + 随机数 A）
    S-->>C: ② ServerHello（选定套件 + 随机数 B + CA 证书 + 临时公钥）
    Note left of C: 校验 CA 证书链，生成客户端临时密钥对 / 预主密钥
    C->>S: ③ ClientKeyExchange + ChangeCipherSpec + Finished（切加密）
    S-->>C: ④ ChangeCipherSpec + Finished（握手完成，耗时 2 RTT）

    Note over C,S: === 现代 TLS 1.3（仅需 1 个 RTT，速度翻倍 + 强制 ECDHE 前向安全!）===
    C->>S: ① ClientHello（直接猜中主流椭圆曲线 X25519，顺带把「客户端临时公钥」提前发过去！）
    S-->>C: ② ServerHello（选 X25519 + 服务端临时公钥 + 加密的 CA 证书 + Finished）
    Note left of C: 仅 1 个 RTT 双方已靠 ECDHE 算出相同对称会话密钥！
    C->>S: ③ Finished + 【立刻捎带第一条加密 HTTP 请求业务数据！】
```

> **为什么 TLS 1.3 强制要求 `ECDHE` 前向安全（PFS）？**
> 老版静态 RSA 密钥交换下，黑客可以今天先把你网站的加密流量全部录屏存硬盘；哪怕 5 年后黑客偷到了你的服务器私钥，他可以把 5 年前录下的所有历史密码和隐私全部解密！而 `ECDHE` 每次连接都现生成临时密钥、用完即毁，**就算明天服务器私钥泄露，昨天的历史密文照样永久解不开！**

---

<a id="http5-2-4"></a>
### 2.4 生产必备四概念：Nginx TLS 卸载、SNI、HSTS 与 mTLS 双向认证

| 生产概念 | 一句话工作原理与工程价值 |
|---|---|
| **TLS 卸载（SSL Termination）** | 生产中几乎从不让 Spring Boot Tomcat 自己去配 `.jks` 证书！全部在最外层 **Nginx / 云 SLB 443 端口** 统一配证书解密，Nginx 到内网 Java 8080 走高速内网 HTTP——**证书集中续期 + 省下 Java CPU 解密开销** |
| **SNI（Server Name Indication）** | 1 台公网 Nginx 只有一个 IP，却要挂 `api.a.com` 和 `docs.b.com` 两张不同证书；客户端在 `ClientHello` 里明文带上目标域名，Nginx 就能在解密前精准挑出对应证书 |
| **HSTS（`Strict-Transport-Security`）** | 响应头返回 `Strict-Transport-Security: max-age=31536000; includeSubDomains`，防用户第一次敲 `http://` 时被中间人劫持降级（SSL Strip 攻击） |
| **mTLS（双向认证）** | 普通 HTTPS 是“单向认证”（只验网站真假）；金融接口或 K8s Istio 服务网格还会让服务端反过来校验客户端证书，确保调用方也是受信任的合法机器 |

---

<a id="http5-3"></a>
## 三、最小代码示例（生产 Nginx HTTPS 443 标准配置骨架）

```nginx
# 1. HTTP 80 端口统一永久跳转 HTTPS 443（彻底杜绝明文访问）
server {
    listen 80;
    server_name api.example.com;
    return 301 https://$host$request_uri;
}

# 2. HTTPS 443 边缘网关（TLS 卸载 + 开启 HTTP/2 + HSTS）
server {
    listen 443 ssl http2;                             # 开启 HTTPS + HTTP/2 多路复用（ALPN 协商 h2）
    server_name api.example.com;

    ssl_certificate     /etc/nginx/ssl/fullchain.pem; # ★ 必须含「站点证书 + 中间 CA 链」完整拼接！
    ssl_certificate_key /etc/nginx/ssl/privkey.pem;   # 私钥权限必须严格设 600 防泄漏
    ssl_protocols       TLSv1.2 TLSv1.3;              # 禁用已攻破的 SSLv3 / TLS 1.0 / 1.1
    ssl_session_cache   shared:SSL:10m;               # 复用会话票据加速二次握手
    add_header Strict-Transport-Security "max-age=31536000; includeSubDomains" always;

    location /api/ {
        proxy_pass http://research_backend;           # 内网明文高速转发给 Spring Boot 8080
        proxy_set_header X-Forwarded-Proto https;     # 告诉后端外网入口原本是 HTTPS
    }
}
```
> 关联真实边缘网关配置：[nginx.conf](../../backend/docker/nginx/nginx.conf) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/nginx/nginx.conf) ｜ 逐行精读见 [16 · Nginx 命令与配置精读](../开发速查手册/16·Nginx命令与配置精读.md)

---

<a id="http5-4"></a>
## 四、本机真机实测与完整四件套演练（零依赖 PowerShell `SslStream` + `curl.exe -v` 透视真实 HTTPS 握手）

不需要在 Windows 额外折腾安装 OpenSSL！直接用 Windows 自带的 **PowerShell `.NET SslStream`** 就能把任意真实 HTTPS 网站的 **TLS 协议版本、对称加密算法、密钥交换位数、CA 担保机构、证书有效期与公钥位数** 原原本本扒出来亲眼核验！

### ① 可直接复制执行的分步命令（Windows PowerShell 5.1）

```powershell
# 实验 1：零依赖 PowerShell 原生 SslStream 直连真实公网 HTTPS 443，打印握手协商结果与 CA 证书明细
$targetHost = "www.baidu.com"
$tcp = New-Object System.Net.Sockets.TcpClient($targetHost, 443)
$ssl = New-Object System.Net.Security.SslStream($tcp.GetStream(), $false)
$ssl.AuthenticateAsClient($targetHost)
$cert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2($ssl.RemoteCertificate)
Write-Host "TLS Protocol   : $($ssl.SslProtocol)"
Write-Host "Cipher Algo    : $($ssl.CipherAlgorithm) ($($ssl.CipherStrength) bit)"
Write-Host "Key Exchange   : $($ssl.KeyExchangeAlgorithm) ($($ssl.KeyExchangeStrength) bit)"
Write-Host "Hash Algo      : $($ssl.HashAlgorithm)"
Write-Host "Cert Subject   : $($cert.Subject)"
Write-Host "Cert Issuer(CA): $($cert.Issuer)"
Write-Host "Valid Period   : $($cert.NotBefore) -> $($cert.NotAfter)"
Write-Host "Public Key     : $($cert.PublicKey.Oid.FriendlyName) ($($cert.PublicKey.Key.KeySize) bit)"
$ssl.Close(); $tcp.Close()

# 实验 2：用 curl.exe -v -I 观察 DNS 解析 + 443 建连 + ALPN 协议协商
curl.exe -v -I --max-time 8 "https://www.baidu.com"
```

### ② 本机真机实测输出与「📖 逐字段白话解读」

```text
# === 实验 1：真实公网 HTTPS 握手与证书拆解输出 ===
TLS Protocol   : Tls12
Cipher Algo    : Aes128 (128 bit)
Key Exchange   : 44550 (256 bit)
Hash Algo      : Sha256
Cert Subject   : CN=baidu.com, O="Beijing Baidu Netcom Science Technology Co., Ltd.", L=Beijing, S=Beijing, C=CN
Cert Issuer(CA): CN=GlobalSign RSA OV SSL CA 2018, O=GlobalSign nv-sa, C=BE
Valid Period   : 07/09/2026 10:32:55 -> 01/24/2027 10:32:55
Public Key     : RSA (2048 bit)

# === 实验 2：curl.exe -v 建连与 ALPN 协商（节选）===
* Host www.baidu.com:443 was resolved.
* IPv4: 157.148.69.151, 157.148.69.186
* ALPN: curl offers http/1.1
* ALPN: server accepted http/1.1
* Established connection to www.baidu.com (157.148.69.151 port 443)
< HTTP/1.1 200 OK
```

**📖 这份实测输出怎么读（逐字段白话翻译）**：

| 输出字段 | 白话含义 | 健康 / 异常判读标准 |
|---|---|---|
| `TLS Protocol: Tls12` | 本次握手协商落地的协议版本为 TLS 1.2（也可把 `$targetHost` 换成支持 TLS 1.3 的站点对比观察 `Tls13`） | 生产只允许 `Tls12` / `Tls13`；若出现 `Tls`（1.0）或 `Tls11` 属高危安全基线不合规 |
| `Cipher Algo: Aes128 (128 bit)` | **对称加密主角！** 握手完以后所有真实 HTTP 报文全用飞快的 128 位 AES 加密传输 | 常见合规强套件为 `Aes128` / `Aes256`；绝不可出现弱算法 `RC4` / `3DES` |
| `Key Exchange: 44550 (256 bit)` | `44550`（十六进制 `0xAE06`）是 Windows Schannel 里 **`CALG_ECDH_EPHEM`（ECDHE 椭圆曲线临时密钥交换）** 的枚举常量！ | 证明本次握手具备 **前向安全（PFS）**，每次连接独立协商临时密钥 |
| `Cert Subject` & `Cert Issuer(CA)` | 证书归属主（百度企业实名 OV 证书）与担保签发公证处（比利时权威 CA `GlobalSign`） | 如果 `Subject` 和 `Issuer` 完全一模一样，说明是“自己给自己担保”的**自签证书**！ |
| `Valid Period` | 证书生效与到期时间戳（现代公网 CA 证书最长有效期已收紧至 ≤ 398 天，逐步向 90 天演进） | 生产必须监控剩余天数，低于 **30 天** 立刻触发续期告警 |
| `Public Key: RSA (2048 bit)` | 证书内置的服务器非对称公钥长度（2048 位 RSA 为行业合规底线，或 256 位 ECC 椭圆曲线） | 低于 2048 位的 RSA 已被现代浏览器拉黑拒绝连接 |

### ③ 异常与边界分支提示
- 若你的网络处于离线内网无法连公网，可将 `$targetHost` 替换为公司内网任意 HTTPS 服务地址，或观察自签证书时 `AuthenticateAsClient` 抛出 `AuthenticationException: The remote certificate is invalid`（直观感受客户端拒绝不受信任 CA 的真实拦截！）；
- 若实验 2 看到代理转发提示，加上 `--noproxy "*"` 可验证直连。

### ④ ⚠️ 演练后环境恢复与清理提醒
- 上述脚本末尾已显式 `$ssl.Close(); $tcp.Close()` 释放 Socket 与句柄，不修改系统任何信任库或项目配置，演练完无需清理。

---

<a id="http5-5"></a>
## 五、HTTPS 与证书运维 ⚠️ 生产避坑红线（正反实例对照）

### ⚠️ 红线 1：后端调用下游 HTTPS 接口图省事写“全放行 `TrustManager` 跳过证书验证” → HTTPS 彻底沦为摆设！

- **❌ 错误写法（安全扫描必爆高危漏洞）**：
  ```java
  // 网上复制粘贴的“绕过 SSL 报错万能代码”：对任何服务器证书都无条件 return 不抛异常！
  TrustManager[] trustAll = new TrustManager[]{ new X509TrustManager() {
      public void checkServerTrusted(X509Certificate[] chain, String authType) {} // ❌ 什么都不验！
      public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
  }};
  // 后果：黑客随便用一张自签假证书做中间人攻击，你的 Java 后端照单全收，把 API Key / 支付秘钥双手奉上！
  ```
- **✅ 正确写法**：
  ```powershell
  # 如果是公司内网自签/私有 CA，正确做法是把合法的私有根 CA 证书导入 JVM 信任库（或专属 TrustStore），绝不关闭校验！
  keytool -importcert -alias corp-root-ca -file corp-root-ca.crt -keystore "$env:JAVA_HOME\lib\security\cacerts"
  ```

### ⚠️ 红线 2：Nginx 只配了站点证书却漏拼中间 CA 证书（没用 `fullchain.pem`）→ 浏览器看着正常，Java/移动端线上全崩！

- **❌ 错误写法（隐蔽度极高的线上事故）**：
  ```nginx
  ssl_certificate /etc/nginx/ssl/domain_only.crt; # ❌ 缺中间 CA 证书！
  # 后果：桌面 Chrome 比较聪明会自动联网补全中间证书，你自测完全正常；
  # 一上线，Java HttpClient / Android / curl 找不到完整信任链，集体狂报 PKIX path building failed！
  ```
- **✅ 正确写法**：
  ```nginx
  # 把「站点证书 + 中间 CA 证书」按顺序合并为 fullchain.pem 一起下发（Let's Encrypt 等平台默认直接提供 fullchain.pem）
  ssl_certificate /etc/nginx/ssl/fullchain.pem;
  ```

### ⚠️ 红线 3：手工买证书配完就忘 → 凌晨证书到期全站直接瘫痪变红屏！

- **❌ 错误做法**：人工在日历记一年后手动替换证书（人员离职/忘记必酿大事故，无数大厂踩过）；
- **✅ 正确做法**：
  - 公网使用 **Certbot / Let's Encrypt** 或 K8s **cert-manager** 全自动签发 + 定时 `nginx -s reload` 零停机续期；
  - 在 Prometheus + Blackbox Exporter 里配置告警规则：**证书剩余有效期 `< 30 天` 强制触发企业微信/钉钉告警**！

---

<a id="http5-6"></a>
## 六、面试必答验收清单

1. **为什么 HTTPS 不全程使用非对称加密，也不全程使用对称加密？**
   - 非对称加密虽不怕公开公钥但计算开销比对称加密慢 **100~1000 倍**，根本扛不住大流量业务数据传输；对称加密极快但无法在不可信公网上安全把钥匙交给对方。HTTPS 完美结合两者：**握手阶段用非对称 + CA 证书验真身并安全协商出对称会话密钥，业务传输全程走高速对称加密**。
2. **CA 证书到底是怎么防住中间人攻击（MITM）的？**
   - CA 用自己的绝密私钥对「目标域名 + 站点公钥 + 有效期」的哈希指纹做了数字签名生成证书；浏览器出厂预装了根 CA 公钥，收到证书后验签比对哈希指纹与域名。中间人即使截获证书想替换成自己的公钥，**因为没有 CA 私钥根本伪造不出合法签名**，浏览器一验签立刻识破拦截。
3. **TLS 1.3 相比 TLS 1.2 做了哪些核心升级？**
   - ① **握手耗时减半（2-RTT → 1-RTT）**：客户端在 `ClientHello` 时提前猜中曲线并带上临时公钥，服务端一个回包就完成密钥协商与证书下发；② **强制前向安全（PFS）**：彻底废除静态 RSA 密钥交换，全部采用临时 `ECDHE`；③ 砍掉 `RC4 / SHA-1 / MD5 / CBC` 等历史上容易被攻破的老旧弱加密套件，大幅缩小攻击面；④ 支持复用会话的 `0-RTT` 极速恢复（注意防重放，仅限幂等 GET）。
4. **Java 后端调第三方 HTTPS 接口突然报 `PKIX path building failed: unable to find valid certification path`，怎么排查？**
   - 根因是当前 JVM 的 `cacerts` 信任库无法验证对方证书链：按顺序排查 ① 对方是否自签/私有 CA 证书（需导入合法根 CA）；② 对方 Nginx 是否漏配中间证书链 `fullchain.pem`；③ 本机 JDK 版本是否过老导致内置根 CA 过期或缺失（如老 JDK 8 不认 Let's Encrypt 新根证书）。

---

<a id="http5-7"></a>
## 七、涉及文件索引

- **站外核心配置（本地 · 网页版双入口）**：
  - [nginx.conf](../../backend/docker/nginx/nginx.conf) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/nginx/nginx.conf)（本项目边缘网关配置，生产上线可在 `server` 块直接叠加本课 443 TLS 卸载配置）
- **站内关联讲义与速查**：
  - [00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ [04 · 长连接与 SSE](./04·长连接与SSE.md) ｜ [06 · 从 URL 到响应全链路解剖](./06·从URL到响应.md)
  - [A1 · 安全认证与鉴权实战](../高级后端进阶/A1·安全认证与鉴权实战.md) ｜ [16 · Nginx 命令与配置精读](../开发速查手册/16·Nginx命令与配置精读.md) ｜ [18 · 全站高频术语词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

---

<a id="http5-8"></a>
## 八、常见疑问与问答记录（Q&A）

> 后续精读本课或配置线上 HTTPS 证书时产生的追问（如“TLS 1.3 的 0-RTT 为什么存在重放攻击风险？”、“OCSP Stapling 在线证书吊销装订有什么用？”等），均按 `Q1 / Q2` 详细沉淀于此。
