# 04 · Maven 依赖与构建——从 pom 到可运行 jar

> **前置**：Java 基础、Spring Boot 项目结构
> **定位**：把 Maven 从“会敲 `mvn clean package`”补到“能解释依赖冲突、BOM、插件、多模块和私服”。
> **项目参照**：[`backend/pom.xml`](../../backend/pom.xml) [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/pom.xml)

---

## 一、Maven 到底解决什么问题

```text
① 依赖管理：声明 groupId/artifactId/version，自动下载传递依赖
② 构建生命周期：编译 → 测试 → 打包 → 安装/部署
③ 约定目录：src/main/java、src/main/resources、src/test/java
④ 插件机制：编译、测试、打包、Spring Boot repackage 都由插件完成
```

Maven 不负责“运行”，它负责把项目**构建成可运行的产物**（jar/war）。

### 1.1 没有 Maven 之前：jar 靠手工放进 classpath

Maven 之前（以及 Ant 时代），依赖不是“声明坐标自动下载”，而是：

```text
① 到官网/第三方站点下载 jar
② 放进项目的 lib/ 目录（Web 项目放 WEB-INF/lib/）
③ 在 IDE 里手动 Add JARs / Build Path
④ 构建脚本里把 lib/*.jar 拼进 classpath
```

普通 Java 项目：

```text
demo/
├── lib/
│   ├── mysql-connector-java-8.0.33.jar
│   ├── spring-context-5.3.x.jar
│   └── ...
├── src/
└── build.xml          ← Ant 脚本
```

Ant 的 `build.xml` 典型写法：

```xml
<target name="compile">
  <javac srcdir="src" destdir="build/classes" encoding="UTF-8">
    <classpath>
      <fileset dir="lib" includes="*.jar"/>
    </classpath>
  </javac>
</target>
```

Web 项目：

```text
src/main/webapp/WEB-INF/lib/*.jar   ← 运行时依赖直接丢这里
```

IDE 里则是在项目属性中手动添加：

```text
Eclipse: Project → Properties → Java Build Path → Libraries → Add JARs
IDEA:    File → Project Structure → Modules → Dependencies → + JARs or directories
```

这种方式的核心问题：

| 问题 | 说明 |
|---|---|
| 没有传递依赖 | 用 Spring 还要自己把 spring-core、spring-beans、commons-logging 等一个个下载齐 |
| 版本冲突靠人眼 | `lib/` 里同时存在两个版本的 Jackson，谁先被 classpath 加载就用谁 |
| 仓库不可复用 | 每个项目一份 jar，甚至提交进 Git；升级要全项目替换 |
| 构建不可移植 | 换台电脑要重新配 Build Path；Ant 脚本各写各的 |
| 没有统一坐标 | 无法回答“这个 jar 从哪来、谁依赖它、许可证是什么” |

后来 Ant + Ivy 补上了“依赖解析”，Gradle 进一步把构建脚本和依赖管理合在一起；Maven 的核心贡献是 **POM（项目对象模型）+ 坐标（GAV）+ 中央仓库 + 传递依赖**。

> 如果你说的“模块”是 Java 9 的 `module-info.java`，那是**运行时模块系统（JPMS）**，和 Maven 的依赖导入是两件事：JPMS 管 `module-path` 上的模块边界，Maven 管“把哪些 jar 下载到本地、怎么放进 classpath/module-path”。

### 1.2 Maven 的依赖默认装在哪

Maven 下载的依赖和 `mvn install` 安装的项目，默认都在**本地仓库**：

```text
Windows:  C:\Users\<用户名>\.m2\repository
macOS/Linux: ~/.m2/repository
```

本机示例：

```text
C:\Users\Administrator\.m2\repository
```

目录按 `groupId/artifactId/version` 分层：

```text
~/.m2/repository/
└── org/springframework/boot/spring-boot-starter-web/3.5.x/
    ├── spring-boot-starter-web-3.5.x.jar
    ├── spring-boot-starter-web-3.5.x.pom
    └── _remote.repositories
```

几个容易混的点：

- `mvn install`：把**当前项目**的产物装进本地仓库，供其他本地项目依赖；
- `mvn deploy`：把产物发布到远程仓库（Nexus/Artifactory），不是本地；
- 依赖 jar 第一次下载后缓存在本地仓库；`-U` 强制更新 SNAPSHOT；
- 本地仓库是**按用户**隔离的；CI 机器有自己的 `~/.m2`（通常还会做缓存）；
- 不要把 `.m2/repository` 提交到 Git，也不要把整个本地仓库拷进项目。

查看/修改本地仓库路径：

```bash
# 查看当前生效的本地仓库
mvn help:evaluate -Dexpression=settings.localRepository -q -DforceStdout

# 查看完整生效配置（含 settings.xml / profile）
mvn help:effective-settings
```

`settings.xml` 覆盖：

```xml
<settings>
  <localRepository>D:\maven-repository</localRepository>
</settings>
```

优先级大致是：

```text
命令行 -Dmaven.repo.local=...  >  settings.xml 的 <localRepository>  >  默认 ~/.m2/repository
```

> 项目里的 `pom.xml` 只声明“要什么”，不决定“下载到哪”；下载位置由 Maven 的 settings/命令行决定。

---

## 二、pom.xml 的骨架

```xml
<project>
  <modelVersion>4.0.0</modelVersion>

  <groupId>com.example</groupId>
  <artifactId>demo</artifactId>
  <version>1.0.0-SNAPSHOT</version>
  <packaging>jar</packaging>

  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.x</version>
    <relativePath/>
  </parent>

  <properties>
    <java.version>21</java.version>
  </properties>

  <dependencies>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
  </dependencies>

  <build>
    <plugins>
      <plugin>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-maven-plugin</artifactId>
      </plugin>
    </plugins>
  </build>
</project>
```

关键点：

- `parent` 继承 Spring Boot 的依赖版本管理（BOM），所以 starter 通常不用写版本；
- `properties` 里的 `java.version` 会被 Boot parent 映射到编译插件；
- `packaging=jar` 是默认；多模块聚合工程用 `pom`。

---

## 三、生命周期与常用命令

```text
validate → compile → test → package → verify → install → deploy
             ↑                                ↑
          编译 .java                      装到本地仓库
```

```bash
mvn clean package                 # 清理 + 编译 + 测试 + 打包
mvn clean package -DskipTests     # 跳过测试（仍编译测试代码）
mvn clean package -Dmaven.test.skip=true  # 测试代码也不编译
mvn test                          # 只跑测试
mvn install                       # 安装到 ~/.m2/repository
mvn spring-boot:run               # 直接启动 Boot 应用
mvn -pl backend -am package       # 多模块：只构建 backend 及其依赖模块
mvn -U clean package              # 强制更新 SNAPSHOT
mvn -o package                    # 离线构建
```

生命周期是**顺序执行**的：跑 `package` 会自动先跑 `compile`、`test`。

---

## 四、依赖作用域（scope）

| scope | 编译 | 测试 | 运行 | 打包进产物 | 典型用途 |
|---|---|---|---|---|---|
| `compile`（默认） | ✅ | ✅ | ✅ | ✅ | Spring、业务依赖 |
| `provided` | ✅ | ✅ | ❌ | ❌ | Servlet API、Lombok（编译期） |
| `runtime` | ❌ | ✅ | ✅ | ✅ | JDBC 驱动 |
| `test` | ❌ | ✅ | ❌ | ❌ | JUnit、Mockito |
| `system` | ✅ | ✅ | ✅ | ❌ | 本地 jar（不推荐） |
| `import` | — | — | — | — | 仅用于 `dependencyManagement` 导入 BOM |

常见错误：

- 驱动写成默认 `compile` 也能跑，但语义上应是 `runtime`；
- Lombok 用 `provided`/`optional`，避免打进运行包；
- `test` 依赖不要在 `src/main` 里引用。

---

## 五、依赖冲突：Maven 怎么选版本

Maven 的传递依赖会出现同一个库的多个版本，调解规则：

```text
① 路径最短优先（nearest definition）
② 路径一样长，先声明优先（first declaration wins）
③ 可以用 <exclusions> 排除、<dependencyManagement> 锁定版本
```

排查命令：

```bash
mvn dependency:tree
mvn dependency:tree -Dincludes=com.fasterxml.jackson.core:jackson-databind
mvn dependency:analyze          # 哪些声明了没用、哪些用了没声明
mvn help:effective-pom          # 看最终生效的 pom（含 parent/BOM）
```

典型症状：

- `NoSuchMethodError` / `ClassNotFoundException`：运行时加载了另一个版本；
- `AbstractMethodError`：接口和实现版本不匹配；
- 测试通过、打包运行失败：scope 或插件打包漏了依赖。

---

## 六、BOM 与 dependencyManagement

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-dependencies</artifactId>
      <version>3.5.x</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
```

- `dependencyManagement` 只**锁版本**，不引入依赖；
- `dependencies` 才是真正引入；
- 子模块继承 parent 的 `dependencyManagement`，避免各模块版本漂移；
- 不要随意覆盖 BOM 里的版本，除非明确知道兼容性。

---

## 七、插件：构建动作的真正执行者

| 插件 | 作用 | 常见配置 |
|---|---|---|
| `maven-compiler-plugin` | 编译 Java | `release` / `source` / `target` |
| `maven-surefire-plugin` | 跑单元测试 | 排除集成测试、参数 |
| `maven-failsafe-plugin` | 跑集成测试 | `verify` 阶段 |
| `spring-boot-maven-plugin` | 打可执行 fat jar | `repackage`、mainClass |
| `maven-resources-plugin` | 资源过滤/编码 | `encoding` |
| `maven-jar-plugin` | 普通 jar | `manifest` |

Spring Boot 可执行 jar：

```bash
mvn clean package
java -jar target/demo-1.0.0-SNAPSHOT.jar
```

`spring-boot-maven-plugin` 的 `repackage` 会把依赖打进去，并生成 `Main-Class`/`Start-Class`；普通 `jar` 插件打出的包不能直接 `java -jar`（缺依赖）。

---

## 八、多模块工程

```text
parent（packaging=pom）
├── common        （工具/领域模型）
├── dao           （持久层）
├── service       （业务）
└── web           （启动类/Controller）
```

parent：

```xml
<packaging>pom</packaging>
<modules>
  <module>common</module>
  <module>dao</module>
  <module>service</module>
  <module>web</module>
</modules>
```

子模块：

```xml
<parent>
  <groupId>com.example</groupId>
  <artifactId>demo-parent</artifactId>
  <version>1.0.0-SNAPSHOT</version>
  <relativePath>../pom.xml</relativePath>
</parent>
```

注意：

- 模块间依赖用坐标，不要用相对路径 jar；
- `mvn -pl web -am package` 会先构建 web 依赖的模块；
- 循环依赖说明分层有问题，先拆接口/事件，不要靠 Maven 硬绕。

---

## 九、settings.xml、私服与镜像

`~/.m2/settings.xml` 管“去哪下载、用什么账号”：

```xml
<mirrors>
  <mirror>
    <id>nexus</id>
    <mirrorOf>*</mirrorOf>
    <url>https://nexus.example.com/repository/maven-public/</url>
  </mirror>
</mirrors>

<servers>
  <server>
    <id>nexus-releases</id>
    <username>deploy</username>
    <password>******</password>
  </server>
</servers>
```

要点：

- `pom.xml` 里的 `distributionManagement` 配“发布到哪”，`settings.xml` 配“账号密码”；
- 密码不要写进仓库，用 CI 变量/凭据管理；
- SNAPSHOT 可覆盖，release 版本不可重复发布；
- 私服地址变化时，优先改 `settings.xml` 的 mirror，不要改每个项目的 pom。

---

## 十、Profile：构建期 vs 运行期

```xml
<profiles>
  <profile>
    <id>prod</id>
    <properties>
      <!-- 只影响 mvn spring-boot:run；打成 jar 后仍由运行参数/环境变量决定 Spring profile -->
      <spring-boot.run.profiles>prod</spring-boot.run.profiles>
    </properties>
  </profile>
</profiles>
```

```bash
mvn -Pprod spring-boot:run          # 构建期选择 Maven profile
java -jar app.jar --spring.profiles.active=prod   # 运行期选择 Spring profile
```

容易混：

```text
Maven profile：影响构建（打包哪些资源、哪个环境配置、插件参数）
Spring profile：影响运行时（加载 application-{profile}.yml、Bean 条件）
```

Maven profile 不会自动激活 Spring profile；打包后的 `java -jar` 要靠启动参数或 `SPRING_PROFILES_ACTIVE` 环境变量。不要在 Maven profile 里塞业务配置；运行时配置交给 Spring profile/配置中心。

---

## 十一、常见问题速查

| 现象 | 优先检查 |
|---|---|
| 依赖下载失败 | 网络/镜像、`settings.xml`、私服权限、`-U` |
| 版本冲突 | `mvn dependency:tree`、`dependencyManagement`、exclusions |
| 编译 JDK 不对 | `java.version`、`maven-compiler-plugin`、`JAVA_HOME` |
| 打包后启动缺类 | scope、fat jar 插件、`repackage` 是否执行 |
| 中文乱码 | `project.build.sourceEncoding=UTF-8`、资源插件 |
| 测试跳过不彻底 | `-DskipTests` vs `-Dmaven.test.skip=true` |
| 多模块找不到依赖 | 先 `mvn install` 父工程/依赖模块，或 `-am` |

---

## 十二、验收

```text
□ 能解释 compile / provided / runtime / test 的区别
□ 能用 dependency:tree 定位一次版本冲突并给出两种解法
□ 能说清 parent、dependencyManagement、BOM 的关系
□ 能解释 spring-boot-maven-plugin 的 repackage 做了什么
□ 能设计一个三模块工程，并说明构建顺序
□ 能区分 Maven profile 与 Spring profile
```

---

## 一句话

```text
Maven 管“依赖怎么选、代码怎么编、产物怎么打、发到哪”；
会看 dependency:tree 和 effective-pom，比背生命周期更能解决实际问题。
```
