# 03 · Spring XML 到 Boot 自动装配——配置到底被谁接管了

> **前置**：[01·SSM 整合](01·SSM整合.md)、[SP5·启动流程与自动配置原理](../Spring基础实战/SP5·启动流程与自动配置原理.md)
> **下一课**：[04·Maven 依赖与构建](04·Maven依赖与构建.md)
> **定位**：把 XML 时代的每个配置项，逐项对上 Boot 的 starter、属性、自动配置类；既看懂老项目，也能解释 Boot 为什么“少配置”。

---

## 一、先纠正一个误解：Boot 不是“不用 Spring 了”

```text
Spring XML 时代：你显式写 BeanDefinition（<bean>、<component-scan>、<tx:annotation-driven>）
Spring Boot：自动配置类在满足条件时，替你注册这些 BeanDefinition
```

所以 Boot 的核心不是“消灭配置”，而是：

```text
starter（依赖） + 自动配置类（默认装配） + 条件注解（按需生效） + 属性（覆盖默认值）
```

用户自己定义的 `@Bean` 优先于自动配置（`@ConditionalOnMissingBean`），这就是“约定优于配置，但允许覆盖”。

---

## 二、XML → Boot 对照表

| XML 时代 | Boot 等价物 | 说明 |
|---|---|---|
| `web.xml` + `ContextLoaderListener` | `@SpringBootApplication` + 内嵌容器 | 根容器由 Boot 启动 |
| `web.xml` 的 `DispatcherServlet` | `DispatcherServletAutoConfiguration` | 自动注册，映射 `/` |
| `<context:component-scan>` | `@ComponentScan`（启动类所在包） | 包外类靠自动配置/`@Import` |
| `<context:property-placeholder>` | `application.yml` + `@ConfigurationProperties` | 类型安全绑定 |
| `<bean id="dataSource">` | `DataSourceAutoConfiguration` + `spring.datasource.*` | HikariCP 默认 |
| `SqlSessionFactoryBean` | `MybatisAutoConfiguration` | starter 自动装配 |
| `MapperScannerConfigurer` | `@MapperScan` 或 `@Mapper` | 扫描 Mapper 接口 |
| `DataSourceTransactionManager` + `<tx:annotation-driven>` | `TransactionAutoConfiguration` | `@Transactional` 直接可用 |
| `<mvc:annotation-driven>` | `WebMvcAutoConfiguration` | `@RestController`、JSON、参数绑定 |
| `InternalResourceViewResolver` | `spring.mvc.view.prefix/suffix` | 或直接前后端分离 |
| `<mvc:default-servlet-handler>` | 静态资源自动处理 | `spring.web.resources.*` |
| `<filter>` / `<listener>` | `FilterRegistrationBean` / `ServletListenerRegistrationBean` | 需要时显式注册 |
| `<mvc:interceptors>` | `WebMvcConfigurer#addInterceptors` | Java 配置 |
| `<multipart-config>` | `spring.servlet.multipart.*` | 自动配置 |

---

## 三、一个数据源 + MyBatis 的迁移示例

### 3.1 迁移前（XML）

```xml
<bean id="dataSource" class="com.zaxxer.hikari.HikariDataSource">
  <property name="jdbcUrl" value="${jdbc.url}"/>
  <property name="username" value="${jdbc.username}"/>
  <property name="password" value="${jdbc.password}"/>
</bean>

<bean id="sqlSessionFactory" class="org.mybatis.spring.SqlSessionFactoryBean">
  <property name="dataSource" ref="dataSource"/>
  <property name="mapperLocations" value="classpath*:mapper/**/*.xml"/>
</bean>

<bean class="org.mybatis.spring.mapper.MapperScannerConfigurer">
  <property name="basePackage" value="com.example.ssm.mapper"/>
</bean>
```

### 3.2 迁移后（Boot）

```yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/demo
    username: root
    password: root

mybatis:
  mapper-locations: classpath*:mapper/**/*.xml
  type-aliases-package: com.example.ssm.entity
```

```java
@SpringBootApplication
@MapperScan("com.example.ssm.mapper")
public class DemoApplication { }
```

被谁接管：

```text
DataSource            → DataSourceAutoConfiguration
SqlSessionFactory     → MybatisAutoConfiguration
Mapper 代理           → @MapperScan / MapperScannerRegistrar
事务管理器            → DataSourceTransactionManagerAutoConfiguration
```

### 3.3 迁移前（MVC XML）

```xml
<context:component-scan base-package="com.example.ssm.controller"/>
<mvc:annotation-driven/>
<mvc:default-servlet-handler/>
```

### 3.4 迁移后（Boot）

```java
@RestController
@RequestMapping("/api/tasks")
public class TaskController {
  // 什么都不用配；WebMvcAutoConfiguration 已注册 HandlerMapping/Adapter/Jackson
}
```

---

## 四、XML 还能不能留？可以，但只建议过渡

```java
@Configuration
@ImportResource("classpath:legacy/applicationContext-legacy.xml")
public class LegacyImportConfig { }
```

适用：

- 老项目迁移期，先把 Boot 跑起来，再逐步拆 XML；
- 第三方库只提供 XML 配置（少见）；
- 需要复用历史 `<bean>` 定义。

不推荐长期保留：

- 条件装配、Profile、属性绑定都不如 Java Config；
- XML 里的 Bean 和自动配置的优先级/顺序更难排查；
- 出问题时 `--debug` 报告里看不出 XML 的来源。

迁移顺序建议：

```text
① 先加 Boot 启动类 + starter，让项目能跑
② 用 @ImportResource 引入旧 XML（过渡）
③ 逐项把 XML Bean 改成 @Configuration/@Bean 或属性
④ 删除 web.xml（WAR 部署除外）
⑤ 最后删 XML，补测试
```

---

## 五、web.xml 里的东西怎么迁

### 1. Filter / Listener

```java
@Bean
public FilterRegistrationBean<EncodingFilter> encodingFilter() {
  FilterRegistrationBean<EncodingFilter> bean = new FilterRegistrationBean<>();
  bean.setFilter(new EncodingFilter());
  bean.addUrlPatterns("/*");
  bean.setOrder(1);
  return bean;
}
```

### 2. Interceptor

```java
@Configuration
public class WebConfig implements WebMvcConfigurer {
  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(new AuthInterceptor())
            .addPathPatterns("/api/**")
            .excludePathPatterns("/api/health");
  }
}
```

### 3. 多数据源/多事务管理器

Boot 不会替你决定用哪个：

```java
@Bean
@Primary
public DataSource primaryDataSource(...) { ... }

@Bean
@Primary
public PlatformTransactionManager primaryTxManager(
        @Qualifier("primaryDataSource") DataSource ds) {
  return new DataSourceTransactionManager(ds);
}
```

多数据源场景详见 [T11·@DS 多数据源](../技术栈补齐实战/00·课程总纲.md)。

---

## 六、自动配置的排查方法

```text
① 启动加 --debug：看 Condition Evaluation Report（哪些生效/跳过、为什么）
② /actuator/conditions：运行时看条件评估
③ /actuator/beans：看容器里到底有哪些 Bean、类型是什么
④ 直接读自动配置类源码：看 @ConditionalOnXxx 和 @Bean
```

参考：

- [SP5·启动流程与自动配置原理](../Spring基础实战/SP5·启动流程与自动配置原理.md)
- [SB1·自动配置原理深入](../SpringBoot实战/SB1·自动配置原理深入.md)

---

## 七、迁移踩坑清单

```text
□ 包扫描边界：启动类所在包外的类不会被 @ComponentScan 扫到
□ 重复 Bean：XML 和 @Bean 定义了同一个类型 → 冲突或覆盖，先查 /actuator/beans
□ 自动配置不生效：缺 starter、条件不满足、被自定义 Bean 让位
□ 多个 DataSource：事务管理器必须明确 @Primary/Qualifier
□ WAR 部署：需要 SpringBootServletInitializer，不能只靠 main()
□ 静态资源 404：检查 spring.web.resources 和拦截器路径
□ JSON 不返回：缺 Jackson 或返回类型/注解不对
□ Profile 混用：Maven profile 管构建，Spring profile 管运行时，别混为一谈
```

---

## 八、验收

```text
□ 能任选 5 个 XML 配置项，说出对应的 Boot starter/属性/自动配置类
□ 能解释 @ConditionalOnMissingBean 如何实现“用户配置优先”
□ 能用 @ImportResource 做过渡迁移，并说明为什么不建议长期保留
□ 能用 --debug / /actuator/conditions 解释某个自动配置为什么没生效
□ 能说清 web.xml 的 Filter、Listener、DispatcherServlet 在 Boot 里怎么注册
```

---

## 一句话

```text
XML 到 Boot 不是“配置消失”，而是“配置从显式 BeanDefinition 变成 starter + 条件 + 属性”；
看懂对照表，就能在两者之间来回翻译。
```
