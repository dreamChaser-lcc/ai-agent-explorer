# 01 · SSM 整合——XML 时代的 Spring + Spring MVC + MyBatis

> **前置**：Spring IoC/AOP 基础、MyBatis CRUD 基础
> **下一课**：[02·MyBatis 进阶](02·MyBatis进阶（resultMap·延迟加载·二级缓存）.md)
> **定位**：看懂“没有 Boot 之前”一个 Web 项目怎么把三层接起来；不要求背 XML，要求能画出启动链路、说清每个配置的作用。

---

## 一、SSM 不是新框架，是三个框架的组合

```text
S1 Spring      → IoC 容器、AOP、事务
S2 Spring MVC  → DispatcherServlet、Controller、参数绑定、JSON
M            → MyBatis：SqlSessionFactory、Mapper、SQL 映射
```

整合的本质：**让 Spring 容器管理 MyBatis 的 `SqlSessionFactory` / Mapper，让 Spring MVC 的 Controller 能调用 Service，让事务由 Spring 统一控制。**

---

## 二、XML 工程的目录骨架

```text
src/main/webapp/WEB-INF/web.xml          ← Web 应用入口
src/main/resources/applicationContext.xml ← 根容器：Service/DataSource/MyBatis/事务
src/main/resources/spring-mvc.xml         ← MVC 子容器：Controller/视图/JSON
src/main/resources/mybatis-config.xml     ← MyBatis 全局设置
src/main/resources/mapper/*.xml           ← SQL 映射
src/main/resources/jdbc.properties        ← 数据源参数
```

### 2.1 `web.xml`：两个容器 + 一个前端控制器

```xml
<!-- 根容器：由 ContextLoaderListener 启动 -->
<context-param>
  <param-name>contextConfigLocation</param-name>
  <param-value>classpath:applicationContext.xml</param-value>
</context-param>
<listener>
  <listener-class>org.springframework.web.context.ContextLoaderListener</listener-class>
</listener>

<!-- 字符编码 -->
<filter>
  <filter-name>encodingFilter</filter-name>
  <filter-class>org.springframework.web.filter.CharacterEncodingFilter</filter-class>
  <init-param><param-name>encoding</param-name><param-value>UTF-8</param-value></init-param>
</filter>
<filter-mapping>
  <filter-name>encodingFilter</filter-name>
  <url-pattern>/*</url-pattern>
</filter-mapping>

<!-- 子容器：Spring MVC 的 DispatcherServlet -->
<servlet>
  <servlet-name>springMvc</servlet-name>
  <servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class>
  <init-param>
    <param-name>contextConfigLocation</param-name>
    <param-value>classpath:spring-mvc.xml</param-value>
  </init-param>
  <load-on-startup>1</load-on-startup>
</servlet>
<servlet-mapping>
  <servlet-name>springMvc</servlet-name>
  <url-pattern>/</url-pattern>
</servlet-mapping>
```

关键：**根容器（Service/DAO/事务）和 MVC 子容器（Controller）是父子关系**。子容器能拿到父容器的 Bean，父容器拿不到子容器。

### 2.2 `applicationContext.xml`：Service + DataSource + MyBatis + 事务

```xml
<!-- 只扫 Service，不扫 Controller -->
<context:component-scan base-package="com.example.ssm.service"/>

<context:property-placeholder location="classpath:jdbc.properties"/>

<!-- 数据源 -->
<bean id="dataSource" class="com.zaxxer.hikari.HikariDataSource">
  <property name="jdbcUrl" value="${jdbc.url}"/>
  <property name="username" value="${jdbc.username}"/>
  <property name="password" value="${jdbc.password}"/>
</bean>

<!-- MyBatis 的 SqlSessionFactory -->
<bean id="sqlSessionFactory" class="org.mybatis.spring.SqlSessionFactoryBean">
  <property name="dataSource" ref="dataSource"/>
  <property name="configLocation" value="classpath:mybatis-config.xml"/>
  <property name="mapperLocations" value="classpath*:mapper/**/*.xml"/>
</bean>

<!-- 扫描 Mapper 接口，生成代理 Bean -->
<bean class="org.mybatis.spring.mapper.MapperScannerConfigurer">
  <property name="basePackage" value="com.example.ssm.mapper"/>
  <property name="sqlSessionFactoryBeanName" value="sqlSessionFactory"/>
</bean>

<!-- 事务管理器 + 注解事务 -->
<bean id="transactionManager"
      class="org.springframework.jdbc.datasource.DataSourceTransactionManager">
  <property name="dataSource" ref="dataSource"/>
</bean>
<tx:annotation-driven transaction-manager="transactionManager"/>
```

### 2.3 `spring-mvc.xml`：只扫 Controller

```xml
<!-- 只扫 Controller，避免和根容器重复扫描 -->
<context:component-scan base-package="com.example.ssm.controller"/>

<!-- @RequestMapping / @ResponseBody / 参数绑定 -->
<mvc:annotation-driven/>

<!-- 静态资源交给 Servlet 容器，避免被 DispatcherServlet 拦掉 -->
<mvc:default-servlet-handler/>

<!-- 如果返回 JSP 视图： -->
<bean class="org.springframework.web.servlet.view.InternalResourceViewResolver">
  <property name="prefix" value="/WEB-INF/views/"/>
  <property name="suffix" value=".jsp"/>
</bean>
```

### 2.4 `mybatis-config.xml` 与 Mapper XML

```xml
<configuration>
  <settings>
    <setting name="mapUnderscoreToCamelCase" value="true"/>
    <setting name="lazyLoadingEnabled" value="true"/>
    <setting name="aggressiveLazyLoading" value="false"/>
  </settings>
  <typeAliases>
    <package name="com.example.ssm.entity"/>
  </typeAliases>
</configuration>
```

```xml
<!-- mapper/ResearchTaskMapper.xml -->
<mapper namespace="com.example.ssm.mapper.ResearchTaskMapper">
  <select id="selectById" resultType="ResearchTask">
    SELECT id, task_no, title, status, created_at
    FROM research_task
    WHERE id = #{id}
  </select>
</mapper>
```

---

## 三、启动链路（面试常问）

```text
Tomcat 启动
  → 读 web.xml
  → ContextLoaderListener 创建【根容器】，加载 applicationContext.xml
      → Service / DataSource / SqlSessionFactory / Mapper 代理 / 事务管理器
  → DispatcherServlet 创建【MVC 子容器】，加载 spring-mvc.xml
      → Controller / HandlerMapping / HandlerAdapter / 视图解析器
  → 请求进入 DispatcherServlet
      → Controller → Service（根容器）→ Mapper（MyBatis 代理）→ DataSource
```

一句话：**根容器管“业务和持久化”，子容器管“Web 层”，子容器可以依赖父容器。**

---

## 四、Boot 等价写法（先建立对照）

依赖：

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-web</artifactId>
</dependency>
<dependency>
  <groupId>org.mybatis.spring.boot</groupId>
  <artifactId>mybatis-spring-boot-starter</artifactId>
  <version>3.x</version>
</dependency>
<dependency>
  <groupId>com.mysql</groupId>
  <artifactId>mysql-connector-j</artifactId>
  <scope>runtime</scope>
</dependency>
```

启动类与配置：

```java
@SpringBootApplication
@MapperScan("com.example.ssm.mapper")
public class SsmApplication {
  public static void main(String[] args) {
    SpringApplication.run(SsmApplication.class, args);
  }
}
```

```yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/demo?useUnicode=true&characterEncoding=utf8
    username: root
    password: root

mybatis:
  mapper-locations: classpath*:mapper/**/*.xml
  type-aliases-package: com.example.ssm.entity
  configuration:
    map-underscore-to-camel-case: true
    lazy-loading-enabled: true
    aggressive-lazy-loading: false
```

Boot 替你做了：

```text
web.xml / ContextLoaderListener / DispatcherServlet → 内嵌 Tomcat + DispatcherServletAutoConfiguration
applicationContext.xml 的 DataSource → DataSourceAutoConfiguration
SqlSessionFactory / MapperScanner → MybatisAutoConfiguration（或你显式 @MapperScan）
DataSourceTransactionManager / tx:annotation-driven → TransactionAutoConfiguration
```

详见 [03·Spring XML 到 Boot 自动装配](03·SpringXML到Boot自动装配.md)。

---

## 五、SSM 整合的六个坑

1. **父子容器重复扫描**：根容器和 MVC 容器都扫了 `com.example.ssm`，Service 被创建两次、事务代理也可能错。根容器只扫 Service/DAO，MVC 只扫 Controller。
2. **`@Transactional` 不生效**：没有 `<tx:annotation-driven/>`、没有事务管理器、方法自调用、异常被吞、类没被 Spring 管理——这些和 [SP4·事务传播与失效场景](../Spring基础实战/SP4·事务传播与失效场景.md) 是同一批坑。
3. **Mapper 注入失败**：`MapperScannerConfigurer` 的 `basePackage` 写错，或接口没有对应 XML；XML 的 `namespace` 必须等于接口全限定名。
4. **mapperLocations 路径不对**：`classpath*:mapper/**/*.xml` 才能扫到 jar/多目录；`classpath:` 只取第一个。
5. **静态资源 404**：DispatcherServlet 映射 `/` 后，需要 `<mvc:default-servlet-handler/>`（Boot 由 `WebMvcAutoConfiguration` 处理）。
6. **JSON 不返回**：缺少 Jackson 依赖或 `<mvc:annotation-driven/>`；返回对象时要有 `@ResponseBody` / `@RestController`。

---

## 六、最小验收

```text
□ 能画出 web.xml → 根容器 → MVC 子容器 → Controller → Service → Mapper 的链路
□ 能说出 MapperScannerConfigurer 和 @MapperScan 的关系
□ 能解释为什么 @Transactional 必须配事务管理器和 tx:annotation-driven
□ 能指出根容器/子容器各应该扫描哪些包
□ 能把这套 XML 映射到 Boot 的 starter/属性/自动配置
```

---

## 一句话

```text
SSM 整合 = 用 Spring 容器把 DataSource、SqlSessionFactory、Mapper、事务和 Controller 串起来；
Boot 没有推翻这套模型，只是把“显式 XML”换成了“starter + 自动配置 + 属性”。
```
