# CourseHub 中的设计模式

| 模式 | 位置 | 具体做法 |
|---|---|---|
| 代理（AOP） | `aop/LogAspect.java` | `@Aspect` + `@Pointcut` 命中所有 controller 方法，`@After` 统一写操作日志；业务方法内不侵入日志代码 |
| 责任链 / 过滤器 | `config/MenuAuthorizationFilter.java`、`filter/AccessLogFilter.java` | 继承 Shiro `AccessControlFilter`，按 URI 与方法逐层判断：首页放行 → admin 放行 → 写操作拒绝 → 菜单 URL 前缀匹配；访问日志 Filter 独立挂在链上 |
| 模板方法 | `config/UserRealm.java` | 继承 `AuthorizingRealm`，实现框架留出的 `doGetAuthenticationInfo` / `doGetAuthorizationInfo` 两个钩子，认证与授权流程由父类固定 |
| 工厂（Bean 装配） | `config/ShiroConfig.java`、`config/DataSourceParamConfig.java` | 用 `@Bean` 构造 `DefaultWebSecurityManager`、`ShiroFilterFactoryBean`、Druid 数据源，对象创建交给 Spring 容器 |

## 单元测试

`src/test/java/` 下有 JUnit 5 测试：

| 测试类 | 覆盖 |
|---|---|
| `MD5UtilTest` | 9 条：已知向量、空串、null、加盐等价性、盐格式与唯一性 |
| `MenuAuthorizationFilterTest` | 5 条：首页放行、admin 放行、非 GET 拒绝、写操作拒绝、菜单前缀匹配；用子类替换 `getSubject` 隔离 Shiro 上下文 |

`pom.xml` 中已引入 `spring-boot-starter-test`，无新增依赖。
