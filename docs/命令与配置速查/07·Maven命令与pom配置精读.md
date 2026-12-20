# 07 · Maven 命令与 `pom.xml` / `settings.xml` 精读

> **定位**：Java 项目构建与依赖管理工具 **Maven** 的高频命令参数拆解（含 Windows PowerShell 避坑）、本项目真实 `pom.xml` / `micro-lab` 父子多模块 POM / 阿里云镜像 `maven-settings.xml` 逐段精读。
> **返回总览**：[00 · 命令与配置速查总索引](./00·总索引.md) ｜ **关联文件**：[backend/pom.xml](../../backend/pom.xml) / [micro-lab/pom.xml](../../micro-lab/pom.xml) / [maven-settings.xml](../../backend/docker/maven-settings.xml)

---

## 目录

- [一、前端视角秒懂 Maven（和 npm / pnpm 对照）](#mvn-1)
- [二、Maven 高频命令与参数拆解（含 PowerShell 避坑）](#mvn-2)
  - [2.1 生命周期与构建命令](#mvn-2-1)
  - [2.2 精准跑单元测试（本项目最高频）](#mvn-2-2)
  - [2.3 依赖树排查与多模块命令](#mvn-2-3)
- [三、`backend/pom.xml` 逐段精读](#mvn-3)
  - [3.1 父 POM、坐标与属性（parent / GAV / properties）](#mvn-3-1)
  - [3.2 BOM 版本锁定（dependencyManagement）](#mvn-3-2)
  - [3.3 依赖作用域（scope 四大类型）](#mvn-3-3)
  - [3.4 编译插件与注解处理器（Lombok + MapStruct 避坑）](#mvn-3-4)
- [四、多模块父子 POM 精读（`micro-lab/pom.xml`）](#mvn-4)
- [五、`maven-settings.xml` 国内镜像加速逐行精读](#mvn-5)
- [六、Maven 环境变量配置（Windows 必知）](#mvn-6)
  - [6.1 必配系统环境变量与验证命令](#mvn-6-1)
  - [6.2 `MAVEN_OPTS` 与构建期环境变量注入](#mvn-6-2)
  - [6.3 `mvn spring-boot:run` vs `java -jar` 命令行传多个 `-D` / `--` 避坑](#mvn-6-3)
- [七、Maven 核心运行规则（排障必背）](#mvn-7)
  - [7.1 仓库三级查找顺序 & 本地仓库迁移到 D 盘](#mvn-7-1)
  - [7.2 `settings.xml` 优先级与合并规则](#mvn-7-2)
  - [7.3 依赖冲突仲裁两大铁律 & `<exclusions>` 排除](#mvn-7-3)
  - [7.4 `SNAPSHOT` 快照版 vs 正式版更新规则](#mvn-7-4)
  - [7.5 企业选型避坑：为什么不再用 Maven Profile（`-Pdev/-Pprod`）切业务环境？](#mvn-7-5)

---

<a id="mvn-1"></a>
## 一、前端视角秒懂 Maven（和 npm / pnpm 对照）

| 概念 | 前端（npm / pnpm） | Java（Maven） | 本项目文件位置 |
|---|---|---|---|
| **项目清单** | `package.json` | `pom.xml` | `backend/pom.xml` |
| **镜像源配置** | `.npmrc`（淘宝源） | `settings.xml`（阿里云源） | `backend/docker/maven-settings.xml` |
| **依赖仓库缓存** | `node_modules/`（每项目一份） | `~/.m2/repository/`（本机全局共享） | `C:\Users\<用户>\.m2\repository` |
| **编译产物目录** | `dist/` / `.next/` | `target/`（含 `.class` 与 `.jar`） | `backend/target/` |
| **Workspace 多包** | `pnpm-workspace.yaml` | 父 POM `<packaging>pom</packaging>` + `<modules>` | `micro-lab/pom.xml` |

---

<a id="mvn-2"></a>
## 二、Maven 高频命令与参数拆解（含 PowerShell 避坑）

<a id="mvn-2-1"></a>
### 2.1 生命周期与构建命令

Maven 生命周期是**串行流水线**（`validate → compile → test → package → install → deploy`），执行后面的阶段会自动先跑前面所有阶段：

```powershell
# 1. 清空 target/ 并编译（排障/确认代码无语法错）
mvn clean compile

# 2. 打可执行 jar 包（跳过测试，构建部署/Docker 最常用）
mvn clean package -DskipTests
#   -DskipTests          : 编译测试代码，但不运行测试（推荐）
#   -Dmaven.test.skip=true : 连测试代码都不编译，也不运行（更彻底）

# 3. 打包并安装到本地仓库 ~/.m2/repository（多模块项目里，模块 B 依赖模块 A 时必须先 install）
mvn clean install -DskipTests

# 4. 本地直接启动 Spring Boot（支持指定 profile）
mvn spring-boot:run
mvn spring-boot:run "-Dspring-boot.run.profiles=dev"

# 5. 离线下载全部依赖到本地仓库（Dockerfile 分层缓存层专用）
mvn dependency:go-offline -B
#   -B = --batch-mode：批处理安静模式，不打印下载进度条，日志清爽
```

<a id="mvn-2-2"></a>
### 2.2 精准跑单元测试（本项目最高频）

> ⚠️ **Windows PowerShell 5.1 两大必记避坑**：
> 1. **`-D` 参数必须用双引号包起来**（如 `"-Dtest=L5CacheTest"`），否则 PowerShell 会把 `-D` 后面的点号或逗号截断解析出错；
> 2. **务必带 `clean`**（`mvn clean test`）：Windows 下 Surefire 3.5.5 增量编译偶发旧 `.class` 残留或 `failed to discover tests`，带 `clean` 最稳。

```powershell
# 跑单个测试类
mvn clean test "-Dtest=L5CacheTest"

# 跑单个测试类里的某一个方法（#方法名）
mvn clean test "-Dtest=L5CacheTest#shouldCacheTagById"

# 一次跑多个测试类（逗号分隔，整段放进双引号）
mvn clean test "-Dtest=TagControllerTest,TagServiceTest,L5CacheTest,L6EventAndMqTest"

# 通配符匹配（跑所有 L 开头的测试类）
mvn clean test "-Dtest=L*Test"

# 强制刷新远程依赖缓存（遇到本地快照包损坏/拉不到新版本时加 -U）
mvn clean test -U
```

<a id="mvn-2-3"></a>
### 2.3 依赖树排查与多模块命令

```powershell
# 1. 查看完整依赖树（排查 Jar 包冲突、NoSuchMethodError / ClassNotFoundException 神器！）
mvn dependency:tree

# 2. 按关键字过滤依赖树（查某个包到底是谁间接引入的、最终生效什么版本）
mvn dependency:tree "-Dincludes=org.springframework.data:spring-data-redis"
mvn dependency:tree | Select-String "jackson"

# 3. 查看最终生效的完整 POM（含父 POM 继承与变量替换后的真实值）
mvn help:effective-pom

# 4. 多模块项目（如 micro-lab）只构建某一个子模块及其依赖
mvn clean package -pl order-service -am -DskipTests
#   -pl = --projects         : 指定只构建哪个子模块
#   -am = --also-make        : 同时构建它所依赖的兄弟模块
```

---

<a id="mvn-3"></a>
## 三、`backend/pom.xml` 逐段精读

> 对应文件：[backend/pom.xml](../../backend/pom.xml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/pom.xml)

<a id="mvn-3-1"></a>
### 3.1 父 POM、坐标与属性（`parent` / GAV / `properties`）

```xml
<!-- 继承 Spring Boot 官方父工程：自动帮你管好上百个常用依赖的兼容版本号 + 默认插件配置 -->
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.13</version>
    <relativePath/> <!-- 空标签 = 不在本地父目录找，直接去远程仓库下载 -->
</parent>

<!-- GAV 三坐标：Maven 世界里唯一确定一个 Jar 包的“身份证” -->
<groupId>com.aiexplorer</groupId>              <!-- 组织/公司域名的倒写 -->
<artifactId>research-agent-backend</artifactId> <!-- 项目/模块名 -->
<version>0.0.1-SNAPSHOT</version>               <!-- SNAPSHOT = 开发快照版；正式发布去掉后缀 -->

<!-- 集中管理版本号变量，下文用 ${java.version} 引用，升级只改一处 -->
<properties>
    <java.version>21</java.version>
    <spring-cloud.version>2025.0.0</spring-cloud.version>
    <spring-cloud-alibaba.version>2025.0.0.0</spring-cloud-alibaba.version>
</properties>
```

<a id="mvn-3-2"></a>
### 3.2 BOM 版本锁定（`dependencyManagement`）

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.cloud</groupId>
            <artifactId>spring-cloud-dependencies</artifactId>
            <version>${spring-cloud.version}</version>
            <type>pom</type>        <!-- 这不是 Jar 包，而是一份版本清单（BOM） -->
            <scope>import</scope>   <!-- 把清单里的版本规则导入进来，不实际引入任何代码 -->
        </dependency>
    </dependencies>
</dependencyManagement>
```

> **关键区别**：`<dependencyManagement>` 只管“**如果你要用到某个包，应该用哪个版本**”，**不会**真的把包打进项目；真正引入依赖要写在 `<dependencies>` 里（写了之后就不用再手写 `<version>` 了）。

<a id="mvn-3-3"></a>
### 3.3 依赖作用域（`scope` 四大类型）

| `scope` 值 | 编译期可用 | 测试期可用 | 运行/打包进 Jar | 本项目典型例子 |
|---|:-:|:-:|:-:|---|
| **`compile`**（默认不写就是它） | ✅ | ✅ | ✅ | `spring-boot-starter-web`、`spring-kafka`、`mapstruct` |
| **`runtime`** | ❌（写代码不直接 import） | ✅ | ✅ | `postgresql`、`h2`（代码只写 JDBC/JPA 接口，运行时才加载驱动） |
| **`test`** | ❌ | ✅ | ❌（不打进线上 Jar） | `spring-boot-starter-test`、`junit` |
| **`provided`** | ✅ | ✅ | ❌（编译完就没用了，或容器已提供） | `mapstruct-processor`、`lombok-mapstruct-binding` |

> `<optional>true</optional>`（如 `lombok`）：表示“本模块自己用，别人依赖我时不要把这个包传递过去”。

<a id="mvn-3-4"></a>
### 3.4 编译插件与注解处理器（Lombok + MapStruct 避坑）

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-compiler-plugin</artifactId>
    <configuration>
        <!-- 编译时保留方法参数名（Spring MVC 路径变量、MapStruct 多源参数必须开启） -->
        <parameters>true</parameters>
        <!-- 显式声明编译期注解处理器及协作顺序（Lombok 与 MapStruct 共存的经典配置） -->
        <annotationProcessorPaths>
            <path>
                <groupId>org.projectlombok</groupId>
                <artifactId>lombok</artifactId>
                <version>1.18.38</version>
            </path>
            <path>
                <groupId>org.mapstruct</groupId>
                <artifactId>mapstruct-processor</artifactId>
                <version>1.6.3</version>
            </path>
            <!-- 协调器：保证 Lombok 先生成 getter/setter，MapStruct 再读它们生成映射实现类 -->
            <path>
                <groupId>org.projectlombok</groupId>
                <artifactId>lombok-mapstruct-binding</artifactId>
                <version>0.2.0</version>
            </path>
        </annotationProcessorPaths>
    </configuration>
</plugin>
```

---

<a id="mvn-4"></a>
## 四、多模块父子 POM 精读（`micro-lab/pom.xml`）

> 对应文件：[micro-lab/pom.xml](../../micro-lab/pom.xml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/micro-lab/pom.xml)

微服务多模块项目最常见的两个特殊配置：

1. **聚合声明**：父 POM 必须设 `<packaging>pom</packaging>`（不产 jar），并用 `<modules>` 列出所有子服务：
   ```xml
   <packaging>pom</packaging>
   <modules>
       <module>user-service</module>
       <module>order-service</module>
       <module>gateway</module>
   </modules>
   ```
2. **⚠️ 不继承 `spring-boot-starter-parent` 时的经典大坑**：
   如果父 POM 是自建的（只通过 `dependencyManagement` import BOM，没继承 `spring-boot-starter-parent`），必须在 `<pluginManagement>` 里给 `spring-boot-maven-plugin` **显式声明 `<goal>repackage</goal>`**——否则 `mvn package` 打出的只是普通 Jar（没有 `Main-Class`），容器里 `java -jar` 会直接报错 `no main manifest attribute`。

---

<a id="mvn-5"></a>
## 五、`maven-settings.xml` 国内镜像加速逐行精读

> 对应文件：[backend/docker/maven-settings.xml](../../backend/docker/maven-settings.xml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/maven-settings.xml)

```xml
<settings>
    <mirrors>
        <mirror>
            <id>aliyunmaven</id>                                     <!-- 镜像唯一标识 -->
            <mirrorOf>central</mirrorOf>                             <!-- 拦截中央仓库请求（写 * 表示拦截所有仓库） -->
            <name>Aliyun Maven Mirror</name>                         <!-- 易读名称 -->
            <url>https://maven.aliyun.com/repository/public</url>    <!-- 阿里云公共聚合仓地址 -->
        </mirror>
    </mirrors>
</settings>
```

- **本机生效位置**：`C:\Users\<用户名>\.m2\settings.xml`（或 Maven 安装目录 `conf/settings.xml`）；
- **Docker 构建生效位置**：在 `Dockerfile` 里 `COPY docker/maven-settings.xml /root/.m2/settings.xml`，或者命令行临时指定 `mvn -s docker/maven-settings.xml clean package`。

---

<a id="mvn-6"></a>
## 六、Maven 环境变量配置（Windows 必知）

<a id="mvn-6-1"></a>
### 6.1 必配系统环境变量与验证命令

Maven 本身是用 Java 写的，因此必须先有 `JAVA_HOME`，再配 `MAVEN_HOME`：

| 变量名 | 示例值（Windows） | 作用 |
|---|---|---|
| **`JAVA_HOME`** | `D:\softwares\jdk-21` | Maven 启动时靠它找 JDK（⚠️ 不能指向 JRE，且路径不要带 `\bin`） |
| **`MAVEN_HOME`** | `D:\softwares\apache-maven-3.9.9` | Maven 安装根目录（老教程叫 `M2_HOME`，现代统一用 `MAVEN_HOME`） |
| **`Path`**（追加） | `%JAVA_HOME%\bin`<br>`%MAVEN_HOME%\bin` | 让任意终端都能直接敲 `java` 和 `mvn` 命令 |

**配置后立刻验证（PowerShell）**：

```powershell
# 1. 看 Maven 版本、安装路径、实际用到的 JDK 路径（排障第一命令！）
mvn -v
#   重点核对两行：
#     Maven home: D:\softwares\apache-maven-3.9.9
#     Java version: 21.x.x ...   ← 如果这里显示 Java 8/17，说明 JAVA_HOME 配错了！

# 2. 查当前生效的是哪个 mvn（防止装了多个 Maven 或 IDEA 内置版打架）
where.exe mvn

# 3. 查看当前终端里的环境变量值
$env:JAVA_HOME
$env:MAVEN_HOME
```

> ⚠️ **改完系统环境变量后必须重开终端 / 重启 IDEA**，旧终端不会自动刷新 `Path`。

<a id="mvn-6-2"></a>
### 6.2 `MAVEN_OPTS` 与构建期环境变量注入

```powershell
# 1. MAVEN_OPTS：控制 Maven 自身进程（不是业务应用）的 JVM 内存和编码
#    大型多模块编译报 OutOfMemoryError 或控制台中文乱码时设置：
$env:MAVEN_OPTS = "-Xms512m -Xmx1024m -Dfile.encoding=UTF-8"

# 2. 临时切换本次构建使用的 JDK（不改系统全局 JAVA_HOME）
$env:JAVA_HOME = "D:\softwares\jdk-21"
mvn -v

# 3. 给 mvn spring-boot:run 拉起的业务进程注入环境变量（本项目 start-dev-docker.ps1 同款）
$env:SPRING_PROFILES_ACTIVE = "dev-docker"
$env:NACOS_ADDR = "localhost:8848"
mvn spring-boot:run
```

> **易混区分**：
> - `MAVEN_OPTS` → 管 **Maven 自己**（编译打包进程）的 JVM 参数；
> - `JAVA_TOOL_OPTIONS` → 管 **所有 Java 进程**（包含 Maven 自己和 `spring-boot:run` 起来的后端）；
> - `-Dspring-boot.run.jvmArguments="..."` → 只管 `spring-boot:run` 拉起的**业务应用**的 JVM 参数。

<a id="mvn-6-3"></a>
### 6.3 `mvn spring-boot:run` vs `java -jar` 命令行传多个 `-D` / `--` 避坑

> ⚠️ **新手最常踩的大坑**：直接写 `mvn spring-boot:run "-Dserver.port=9090"` **不会生效**！
> **原因**：`mvn spring-boot:run` 默认会 **fork 一个新的子 JVM 进程**来跑你的 Spring Boot 应用；直接挂在 `mvn` 后面的 `-Dserver.port=9090` 只传给了 **Maven 父进程**，子进程压根收不到！

#### ① `mvn spring-boot:run` 正确传多参数写法（统一装进插件专属参数里）

多个配置**不是**写多个 `-Dserver.port=... -Dxxx=...`，而是按类别装进 `spring-boot.run.*` 里，**内部用空格分隔**（PowerShell 5.1 整段用双引号包住）：

```powershell
# 1. 指定单个或多个 Profile（多个用逗号隔开）
mvn spring-boot:run "-Dspring-boot.run.profiles=dev-docker"
mvn spring-boot:run "-Dspring-boot.run.profiles=dev,mybatis"

# 2. 传多个 Spring 业务配置（用 -Dspring-boot.run.arguments，内部每个用 --key=value 空格隔开）
mvn spring-boot:run "-Dspring-boot.run.arguments=--server.port=9090 --app.persistence.mode=jpa --NACOS_ADDR=localhost:8848"

# 3. 传多个 JVM 参数 / 系统属性 -D（用 -Dspring-boot.run.jvmArguments，内部空格隔开）
mvn spring-boot:run "-Dspring-boot.run.jvmArguments=-Xms512m -Xmx512m -Djava.net.preferIPv4Stack=true -DNACOS_ADDR=localhost:8848"

# 4. 组合拳：同时传 profiles + jvmArguments + arguments（不同类别各自写一个 -Dspring-boot.run.*）
mvn spring-boot:run `
  "-Dspring-boot.run.profiles=dev-docker" `
  "-Dspring-boot.run.jvmArguments=-Djava.net.preferIPv4Stack=true -DNACOS_ADDR=localhost:8848" `
  "-Dspring-boot.run.arguments=--server.port=9090 --app.persistence.mode=jpa"
```

#### ② `java -jar`（直接跑打包好的 jar）才是直接写多个 `-D` 或多个 `--`

`java -jar` 没有 Maven 父进程这一层，直接就是业务进程本身，**可以写多个 `-D` 或多个 `--`**，但**顺序千万别放反**：

```powershell
# ✅ 方式 A：多个 -D 系统属性（⚠️ 必须全部放在 -jar 前面！）
java -Xms512m -Xmx512m -Djava.net.preferIPv4Stack=true -Dspring.profiles.active=dev-docker -DNACOS_ADDR=localhost:8848 -Dserver.port=9090 -jar target/research-agent-backend-0.0.1-SNAPSHOT.jar

# ✅ 方式 B：JVM 参数放 -jar 前面 + Spring 业务参数 --key=value 放 jar 后面（最标准、优先级最高）
java -Xms512m -Xmx512m -Djava.net.preferIPv4Stack=true -jar target/research-agent-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=dev-docker --server.port=9090 --app.persistence.mode=jpa
```

**一句话记忆口诀**：
- **`java -jar`**：`-jar` **前面**放多个 `-X` / `-XX` / `-Dkey=value`；`xxx.jar` **后面**放多个 `--key=value`。
- **`mvn spring-boot:run`**：因为会 fork 子进程，不能直接写 `-Dserver.port=9090`，必须通过 `-Dspring-boot.run.profiles`、`-Dspring-boot.run.jvmArguments`（传给子进程的 `-X/-D`）、`-Dspring-boot.run.arguments`（传给子进程的 `--key=value`）转发进去。

---

<a id="mvn-7"></a>
## 七、Maven 核心运行规则（排障必背）

<a id="mvn-7-1"></a>
### 7.1 仓库三级查找顺序 & 本地仓库迁移到 D 盘

Maven 下载一个依赖 Jar 包时，严格按以下顺序查找：

```text
① 本地仓库（默认 C:\Users\<用户>\.m2\repository）
   ↓ 找不到
② settings.xml 配置的镜像/公司私服（如阿里云 maven.aliyun.com / Nexus）
   ↓ 镜像没拦截且找不到
③ Maven 中央仓库（https://repo.maven.apache.org/maven2）
```

**把本地仓库迁到 D 盘（防 C 盘被 Jar 包塞满）**：
在 `~/.m2/settings.xml` 顶层加一行 `<localRepository>`：

```xml
<settings>
    <localRepository>D:\softwares\maven-repo</localRepository>
    <mirrors>...</mirrors>
</settings>
```

<a id="mvn-7-2"></a>
### 7.2 `settings.xml` 优先级与合并规则

Maven 有两份 `settings.xml`，同时存在时会**合并生效，冲突项用户级优先**：

1. **命令行显式指定（最高）**：`mvn -s <路径>/settings.xml ...`
2. **用户级（次高，推荐改这份）**：`C:\Users\<用户>\.m2\settings.xml`（升级 Maven 版本不丢配置）
3. **全局级（兜底）**：`%MAVEN_HOME%\conf\settings.xml`

> **IDEA 常见坑**：IDEA 默认可能用自己内置的 Bundled Maven，和命令行 `mvn` 读的 `settings.xml` 或本地仓库不一致！务必在 `IDEA → Settings → Build, Execution, Deployment → Build Tools → Maven` 里把 **Maven home path / User settings file / Local repository** 统一指向同一套。

<a id="mvn-7-3"></a>
### 7.3 依赖冲突仲裁两大铁律 & `<exclusions>` 排除

当项目间接引入了同一个 Jar 包的两个不同版本（如 `jackson 2.15` 和 `2.18`），Maven 按以下**两条铁律**自动二选一：

1. **铁律一：路径最短优先**
   `A → B → C → X(2.0)`（深度 3） vs `A → D → X(1.0)`（深度 2） → **`X(1.0)` 胜出**（不管版本号谁大谁小！）。
2. **铁律二：路径相同时，先声明者优先**
   `A → B → X(1.0)` vs `A → C → X(2.0)`（深度都是 2） → `pom.xml` 里 `B` 写在 `C` 上面，所以 **`X(1.0)` 胜出**。

**解决冲突的标准做法（`<exclusions>` 精准剔除不需要的传递依赖）**：

```xml
<dependency>
    <groupId>com.example</groupId>
    <artifactId>some-lib</artifactId>
    <version>1.0.0</version>
    <exclusions>
        <!-- 剔除它偷偷带进来的旧版日志/冲突包 -->
        <exclusion>
            <groupId>commons-logging</groupId>
            <artifactId>commons-logging</artifactId>
        </exclusion>
    </exclusions>
</dependency>
```

<a id="mvn-7-4"></a>
### 7.4 `SNAPSHOT` 快照版 vs 正式版更新规则

| 版本类型 | 命名示例 | 本地缓存与更新规则 |
|---|---|---|
| **正式版（Release）** | `3.5.13`、`1.6.3` | **不可变**：下载到本地仓库后，Maven **永远不会**再去远程检查更新（除非手动删本地目录） |
| **快照版（SNAPSHOT）** | `0.0.1-SNAPSHOT` | **开发中可变**：默认每天检查一次远程是否有新包；想立刻拉同事刚推的最新快照，加 **`-U`**（`mvn clean compile -U`）强制刷新 |

> **下载中断踩坑**：如果断网导致本地仓库里残留了 `*.lastUpdated` 空文件，Maven 会记住“上次下载失败”并在短时间内拒绝重试——直接加 `mvn clean compile -U` 强制重拉，或删掉对应包目录即可解决。

<a id="mvn-7-5"></a>
### 7.5 企业选型避坑：为什么不再用 Maven Profile（`-Pdev/-Pprod`）切业务环境？

很多老教程会教用 `pom.xml` 的 `<profiles>`（如 `mvn package -Pprod`）或 `.mvn/maven.config` 来减少命令行参数；**在现代云原生企业里，务必分清它们的边界**：

| 方案 | 现代企业真实用法 | 原因与原则 |
|---|---|---|
| **Maven Profile 切 `dev/test/prod` 业务配置** | ❌ **基本淘汰**（仅老项目保留） | 违反 **“一次构建，到处运行（Build Once, Run Anywhere）”**：测试环境测 `-Ptest` 打的包，上生产又重新用 `-Pprod` 打新包，测试与生产产物不一致极易出事故，且改配置必须重新打包 |
| **Maven Profile 切“构建行为”** | ✅ **合理使用** | 只控制编译/构建期差异（如 CI 跑 `mvn verify -Psonar` 时才启用耗时代码扫描或全量集成测试） |
| **`.mvn/maven.config`** | ✅ **少量用于纯构建提速** | 项目的 Maven 默认 CLI 参数文件，最多放 `-T 1C`（多核并发编译）等构建参数；**绝不放**端口、数据库、Spring Profile 等业务运行配置 |
| **Spring Profile + 环境变量 + Nacos / K8s ConfigMap** | ⭐ **现代企业绝对主流**（本项目采用） | **永远只打 1 个通用 Jar / Docker 镜像**；本地用启动脚本（如 `start-dev-docker.ps1`）或 IDEA Run Configuration，线上用 Nacos 配置中心 + K8s `ConfigMap`/`Secret` 运行时注入 |
