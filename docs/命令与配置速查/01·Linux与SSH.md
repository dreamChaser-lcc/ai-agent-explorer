# 01 · Linux 与 SSH 命令速查

> **定位**：Linux 日常操作、日志检索、进程/网络排查，以及 SSH 远程连接、SCP 文件传输、跳板机与密钥免密的参数级速查词典。
> **返回总览**：[00 · 命令与配置速查总索引](./00·总索引.md) ｜ **关联实战**：[虚拟机 / Docker / K8s 全链路实战复盘](../服务架构/虚拟机DockerK8s实战复盘.md)

---

## 目录

- [一、Linux 常用命令](#linux-1)
  - [1.1 目录与文件（最常用）](#linux-1-1)
  - [1.2 查看文件内容与日志检索](#linux-1-2)
  - [1.3 进程与系统资源](#linux-1-3)
  - [1.4 权限（Linux 多用户核心）](#linux-1-4)
  - [1.5 网络排查](#linux-1-5)
  - [1.6 系统服务与包管理](#linux-1-6)
  - [1.7 文件归档与哈希校验](#linux-1-7)
- [二、SSH 与文件传输命令详解](#linux-2)
  - [2.1 SSH 基础连接与跳板机](#linux-2-1)
  - [2.2 SCP 文件传输与流式管道](#linux-2-2)
  - [2.3 密钥对生成、免密分发与排障](#linux-2-3)

---

<a id="linux-1"></a>
## 一、Linux 常用命令

<a id="linux-1-1"></a>
### 1.1 目录与文件（最常用）

```bash
pwd                    # 当前在哪（print working directory）
ls                     # 列出当前目录文件
ls -l                  # -l long：详细列表（权限/属主/大小/时间）
ls -a                  # -a all：显示隐藏文件（.开头的）
ls -la                 # 组合拳：常用
ls -lh                 # -h human：大小显示成 K/M/G（人性化）
cd <目录>               # 进入目录（change directory）
cd ..                  # 上一级目录（.. = 父目录）
cd ~                   # 回自己家目录（~ = /home/lcc）
cd -                   # 回到上一个待过的目录
mkdir <名字>            # 建目录（make directory）
mkdir -p a/b/c         # -p parents：连父目录一起建（不存在不报错）
cp <源> <目标>          # 复制
cp -r <目录> <目标>     # -r recursive：复制目录必须带
mv <源> <目标>          # 移动/重命名（mv 旧名 新名 = 改名）
rm <文件>              # 删除文件
rm -r <目录>           # -r：删目录
rm -f <文件>           # -f force：不提示强删（危险）
rm -rf <目录>          # ⚠️ 组合拳，删除一切，慎用！rm -rf / 会删系统
```

<a id="linux-1-2"></a>
### 1.2 查看文件内容与日志检索

```bash
cat <文件>             # 整个文件打印到屏幕
head -n 20 <文件>      # 看前 20 行（默认 10 行）
tail -n 30 <文件>      # 看最后 30 行（查日志首选）
tail -f <日志文件>      # -f follow：实时跟踪新增内容（Ctrl+C 退出）——docker logs -f 同款思想
less <文件>            # 分页浏览（q 退出，/ 搜索）
wc -l <文件>           # 数行数
grep "关键字" <文件>    # 过滤含关键字的行（日志排查神器）
grep -i "xxx"          # -i ignore：忽略大小写
grep -n "xxx"          # -n：带行号
grep -A 5 "xxx"        # -A after：匹配行后 5 行也打印（describe pod | grep -A 10 Events 就是它）
grep -r "xxx" <目录>    # -r：递归搜目录里所有文件
grep -v "xxx"          # -v：反选，打印不匹配的行
```

<a id="linux-1-3"></a>
### 1.3 进程与系统资源

```bash
ps aux                # 看所有进程（a 所有终端 / u 以用户格式 / x 含无终端）
ps -ef | grep java    # 找 java 进程（结合 grep 过滤）
top                   # 实时资源监控（q 退出）
free -h               # 内存占用（-h 人性化）
df -h                 # 磁盘分区占用（-h 人性化，df = disk free）
du -sh <目录>          # 目录占用多大（-s summarize 汇总 / -h）
du -sh *              # 当前目录下每个子项多大（找"谁占满了磁盘"）
uptime                # 开机多久 / 负载
kill <PID>            # 杀进程（PID 从 ps 拿）
kill -9 <PID>         # 强制杀（不优雅，救急用）
```

<a id="linux-1-4"></a>
### 1.4 权限（Linux 多用户核心）

```bash
whoami                # 我是谁（当前用户）
sudo <命令>            # 以 root 执行一次（superuser do）
chmod 600 <文件>       # 改权限数字法（6=读写 0=无；4读/2写/1执行）
chmod 700 <目录>       # 7=rwx 全部
chmod 644 <文件>       # 常见文件权限：owner 读写，其他只读
chown lcc:lcc <文件>   # 改属主:属组（change owner）
chown -R lcc:lcc <目录> # -R：目录下全部递归改
sudo -i / sudo su     # 切换到 root 交互终端（慎用，用完全身而退 exit）
```

> **数字权限速记**：`r(读)=4`、`w(写)=2`、`x(执行)=1`，相加填三个位置（owner / group / others）。
> 例如 `chmod 750` = owner 全部(7) + 组读执行(5) + 其他无(0)。SSH 报权限错基本都在调这些。

<a id="linux-1-5"></a>
### 1.5 网络排查

```bash
ip addr               # 查本机 IP（新版 ip 命令，替代 ifconfig）
ip route              # 看默认网关
ping <IP或域名>        # 测连通（-c 4 = 发 4 次，别让它一直发）
curl http://...       # 访问网页/接口（后端自测神器）
curl -s               # -s silent：不显示进度条（脚本里常用）
curl -o /dev/null -w "%{http_code}" URL   # 只看状态码（200/404）
curl -i URL           # 带响应头看
ss -tlnp              # 看本机监听的端口（t=tcp l=listen n=数字 p=进程）替代 netstat
nc -vz <IP> <端口>     # 测端口通不通（telnet 替代）
hostname              # 主机名
```

<a id="linux-1-6"></a>
### 1.6 系统服务与包管理

```bash
systemctl status <服务>                # 看服务状态（如 ssh/docker/k3s）
systemctl start/stop/restart <服务>    # 启/停/重启
systemctl enable <服务>                # 开机自启
systemctl disable <服务>               # 取消开机自启

apt update                            # 刷新软件源索引（改了源必须做）
apt install -y <包名>                  # 装包（-y = yes 不询问）
apt remove <包名>                      # 卸载
apt upgrade -y                        # 升级所有已装包
apt search <关键词>                    # 搜软件
journalctl -u <服务>                   # 看服务日志（systemd 的日志）
journalctl --vacuum-size=100M         # 清理旧日志到 100M 内（救磁盘用）
```

<a id="linux-1-7"></a>
### 1.7 文件归档与哈希校验

```bash
tar czf 包名.tar.gz <目录>      # 打包压缩（c=create z=gzip f=file）
tar xzf 包名.tar.gz            # 解包（x=extract）
tar tvf 包名.tar.gz            # 只看包内容不展开（t=list）
zip/unzip / tar -cvf          # 其他格式，用的少
sha256sum <文件>               # 算文件哈希（传输校验！）
```

---

<a id="linux-2"></a>
## 二、SSH 与文件传输命令详解

<a id="linux-2-1"></a>
### 2.1 SSH 基础连接与跳板机

```bash
# 基础连接
ssh lcc@192.168.157.128
#   结构：ssh 用户名@主机地址
#   首次连接会问指纹 → yes；之后输密码
#   常见参数：
#     -p 2222      端口不是 22 时用（-p 指定端口）
#     -i 密钥文件   指定用哪个私钥
#     -v           verbose 调试，看握手过程

# 在远程执行单条命令（不进入交互，跑完就返回）
ssh lcc@192.168.157.128 hostname
ssh lcc@192.168.157.128 "ls ~ && df -h"    # 多条用引号包

# 跳板机：经 node1 跳 node2
ssh -J lcc@192.168.157.128 lcc@<node2-IP>
#   -J = ProxyJump：先连 -J 后面那台，再从它连最终目标
```

<a id="linux-2-2"></a>
### 2.2 SCP 文件传输与流式管道

```bash
# 文件传输 scp（基于 SSH 的复制，参数含义和 cp 一致）
scp 本地文件 lcc@192.168.157.128:/home/lcc/    # 本地上传
scp lcc@192.168.157.128:/home/lcc/x.tar ./     # 远程下载
scp -r 本地目录 lcc@192.168.157.128:/home/lcc/ # -r 传目录
scp -P 2222 ...                               # 指定端口（大写 P，和 ssh -p 不同！）

# 流式传输（不落中间文件，杜绝截断——绕开本地 tar 截断坑的终极方案）
docker save research-agent:1.0 | gzip | ssh lcc@192.168.157.128 "gunzip | sudo k3s ctr -n k8s.io images import -"
```

<a id="linux-2-3"></a>
### 2.3 密钥对生成、免密分发与排障

```bash
# 密钥对生成与分发
ssh-keygen -t ed25519 -C "lcc@node1"
#   -t = type 算法：ed25519（现代推荐，短且快）vs rsa（老传统 2048/4096）
#   -C = comment 备注：写你的标识，方便知道这是谁的钥
#   交互：路径回车默认；passphrase 回车空（设了则每次使用要输）
#   产物：~/.ssh/id_ed25519（私钥，绝不给别人）
#         ~/.ssh/id_ed25519.pub（公钥，发给服务器）

ssh-copy-id lcc@192.168.157.128
#   把你的公钥追加到目标机的 ~/.ssh/authorized_keys
#   原理：服务器从此"认识你的公钥"，你登录时用私钥证明自己 = 免密

# 免密失败的四大排查
cat ~/.ssh/id_ed25519.pub                            # ① 公钥存在吗
chmod 700 ~/.ssh && chmod 600 ~/.ssh/authorized_keys # ② 权限对吗（在目标机上）
ssh lcc@<IP> hostname                                # ③ 连的机器对吗
sudo tail -f /var/log/auth.log                       # ④ 服务端日志说了啥
```
