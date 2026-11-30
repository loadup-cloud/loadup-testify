# Testify 集成测试设计方案

**研发用 Java 写业务场景，Testify 按用例管理测试数据。** 采用初版的六步生命周期，把创建编号、前后清理、数据库校验时机和失败报告交给框架。研发在一个测试方法里看到三个事实：业务开始前有什么、调用了什么、应该发生什么。普通用例只需改一个 Java 文件。

P1 已实现 `@TestifyTest`、单列唯一键夹具与同步数据库断言，并在真实 MySQL 上验证创建、查询、并行隔离和失败清理。JUnit 扩展注入每次调用独立的 `FixtureSession`。字段断言支持数值与字符串、带容差的时间及 JSON 结构。P2 增加复合键、父子表批量准备与异步等待，仓内 MySQL 集成测试已覆盖对应事务和收尾行为。UPMS 试点在真实 PostgreSQL 18 上通过创建及查询部门下用户两条用例，覆盖父子批量提交、复合键和用例级清理。Pay 的 Payment、Acquire 和 Realtime 使用即时只读断言验证既有事务快照中的业务行，六个类共 70 个 PostgreSQL 测试实例通过。

## 1. 研发如何写第一条用例

以用户服务为例。“创建用户”要求调用前库中没有该用户，“查询用户”要求调用前库中已有该用户。这是两条用例最重要的区别，应该在 Java 里直接读出来。

```java
@TestifyTest
@EnableTestContainers(ContainerType.MYSQL)
class UserServiceIT {

    @Autowired
    UserService userService;

    @Test
    void 创建用户后状态为启用(FixtureSession db) {
        User input = db.given(UserFixture.NEW_USER, "Grace");

        User saved = userService.createUser(input);

        assertThat(saved.getUserId()).isEqualTo(input.getUserId());
        db.expect(UserFixture.row(input), "status", "ACTIVE");
    }

    @Test
    void 可以按编号读取已有用户(FixtureSession db) {
        User existing = db.given(UserFixture.EXISTING_USER, "Grace");

        User found = userService.getUserById(existing.getUserId());

        assertThat(found.getUserName()).isEqualTo("Grace");
    }
}
```

- `NEW_USER` 返回业务输入并用 `reserve` 声明专属键，真正的插入由被测服务完成。
- `EXISTING_USER` 用 `insert` 声明要预置的行，`given` 在提交成功后返回已准备的数据。
- `expect` 登记本例用户的状态期望。Testify 在测试方法成功返回后统一读库校验。

**模块接入一次。** 在已有 Spring Boot 测试模块以 test scope 添加 `loadup-testify`。需要 MySQL 时，在测试侧引入现有容器组件、驱动，并使用模块自己的 schema 或迁移脚本。模块维护者在 `src/test/java` 写一个 `UserFixture`，封装 users 表、业务键、合法输入默认值及常用数据库期望。Testify 提供通用的按键操作，业务含义归模块维护。

**研发逐例使用。** 新增测试时选择已有的业务夹具，调用真实服务，写出本例关心的断言。相同行为换姓名、金额或状态时，用 JUnit 的 `@ValueSource`、`@CsvSource` 或类型化 `@MethodSource`，夹具参数放在数据参数之后。若只验证纯计算逻辑，普通 JUnit 测试即可。

## 2. 一个入口怎样承接六步

`@TestifyTest` 组合 Spring Boot 测试上下文与 Testify 的 JUnit Jupiter 扩展。服务测试按需选择容器，Web 测试自行选择 MockMvc。首版只提供这一种生命周期入口：测试方法正常执行一次，扩展负责方法前后的状态。模块无需为每一类用例维护运行器、配置文件或清理注解。

| 初版步骤 | 新设计的触发点 | 成功与失败时的行为 |
| --- | --- | --- |
| 1. 前置清理 | 解析会话参数后，通过 `given` 调用夹具的 `plan` | 在首次数据库操作前校验并登记归属范围，再按键清理。运行时生成的编号在此刻才可用。 |
| 2. 初始化数据 | 框架在 `given` 中执行计划 | 整份准备计划预检通过后，在短事务中先写父表、后写子表，提交后返回。创建类用例只登记键，跳过初始化。 |
| 3. 执行业务 | 测试方法 | 直接调用服务、HTTP 客户端或业务 Pipeline。Mock 和身份上下文由业务测试设置。 |
| 4. 验证返回或异常 | 测试方法 | 使用 AssertJ 或 JUnit 的类型化断言。预期异常由测试捕获并断言，之后仍可登记本例数据库期望。 |
| 5. 验证数据库 | `afterTestExecution` | 方法成功返回时执行已经登记的期望。业务调用或返回值断言失败时跳过；没有期望时不读库。 |
| 6. 兜底清理 | `afterEach` | 按已登记的范围逆依赖删除，包括准备中途失败的场景。只有清理失败时也要使测试失败；同时存在业务或断言失败时保留首个异常，并附加清理异常。 |

每次普通测试和每次参数化调用都有独立的 `FixtureSession`，保存在该次 JUnit 调用的 `ExtensionContext.Store`。Spring Bean 提供共享的 JDBC 和事务服务。

## 3. 模块维护者的夹具契约

```java
public interface TestifyFixture<I, T> {
    FixturePlan<T> plan(I input);
}
```

夹具定义只通过 `plan` 描述表、键、列和值，并返回测试需要的业务数据。计划按父表、子表顺序声明。创建用例用 `insert` 声明部门，用 `reserve` 登记将由服务生成的用户。查询用例用两个 `insert` 声明部门和用户。

`given` 校验整份计划后才登记所有键。框架在一个事务中逆序预清理、按顺序插入，提交后才返回数据。测试可对已登记键调用 `expect` 或通过 `eventually(Duration)` 配置等待上限。结束时框架统一倒序清理。

小批量数据优先留在 Java 参数中。确有大批量嵌套输入时，可在测试资源放普通 JSON，用 Jackson 绑定为业务 DTO，再调用同一夹具。文件只存业务数据，准备顺序、服务调用和断言仍然在测试代码中可见。首版研发无需学习 YAML case 语法、变量表达式、匹配操作符或六步流程配置。

## 4. 现有组件如何分工

| 组件 | 用在什么地方 | 设计依据 |
| --- | --- | --- |
| Testcontainers | 测试模块通过现有注解选择 MySQL，后续同样接入 PostgreSQL、Redis。Testify 使用注入后的连接。 | 共享实例能减少启动开销；表结构归应用，数据隔离靠每次调用的键。复用现有[容器组件](../loadup-framework/loadup-components/platform/loadup-components-testcontainers/README.md)。 |
| Spring JdbcClient | 执行按键删除、插入和定向查询。复用上下文中的客户端和同数据源事务管理器；多个候选时由模块明确选择。 | Framework 已有[JdbcClient 自动装配](../loadup-framework/loadup-components/data/loadup-components-database/src/main/java/io/github/loadup/components/database/autoconfigure/JdbcTransactionAutoConfiguration.java)。Testify 直接依赖 Spring JDBC API，避免为 SQL 访问带入 ORM。 |
| 业务 Pipeline | 测试显式调用业务 Service 或 Pipeline，按其公开契约验证返回或异常。 | [Pipeline 执行器](../loadup-framework/loadup-components/execution/loadup-components-pipeline/src/main/java/io/github/loadup/components/pipeline/engine/PipelineExecutor.java)支持异常转业务响应，finally stage 的 Exception 会被记录并吞掉。JUnit 需要观察断言和清理失败，因此由 JUnit 扩展拥有测试生命周期。 |
| Testify 自身 | 单个 Starter 制品按包保留夹具契约和 JDBC/JUnit 实现，示例放进测试源集。 | 夹具契约与运行实现由同一调用入口消费，示例覆盖真实数据库，并由测试作用域管理环境依赖。 |

## 5. 数据隔离与失败诊断

- **清理边界。** 仅允许明确的测试数据源、有效表列名和非空等值键。多租户数据把租户列纳入复合键；值使用参数绑定。校验失败时停在第一条 SQL 前。外键保持启用，删除按子表到父表的顺序执行。首版自动清理的最大范围是已声明业务键所拥有的行。
- **事务可见性。** 准备数据先提交，业务按自身事务执行，校验使用可看到新提交的读取，清理单独提交。首版托管夹具遇到测试级外层事务时，在首次写库前报告冲突，避免同步回滚、独立事务与异步线程观察到不同数据。
- **数据库断言。** 单行期望要求实际命中一行，零行和多行分别报告缺失和键歧义。默认立即比较。异步状态才显式设置等待上限，轮询只重新读取数据；SQL 错误立即失败。后台任务可能在断言后继续写入时，测试须等待业务完成信号后再结束。
- **失败输出。** 例如“创建用户后状态为启用 / 数据库校验 / users[user_id=…].status / 期望 ACTIVE / 实际 PENDING”。准备失败应指出操作和键，超时应保留最后一次差异。清理多个范围时尽力完成其余范围，并报告仍需处理的键。进程强制退出后的残留由独占测试库的销毁策略处理。

## 6. 交付路线与验收标准

| 阶段 | 交付 | 验收 |
| --- | --- | --- |
| P1 · 打通一个真实 MySQL 场景 | 实现组合注解、每例会话、单表按键准备与清理、延迟数据库断言。交付上面的创建与查询用例，提供模块接入示例。 | 新研发沿示例在一个 Java 文件中添加用例，无需新建资源文件、手写 SQL 或清理回调。两条用例共享容器并行运行，结束后自己的行消失，预置的第三条记录仍存在。 |
| P2 · 验证复杂场景 | 加入复合键、父子表批量准备、异步有界等待。在 UPMS 选部门与用户场景，在 Pay 选按业务键验证落库的场景。 | 准备中途失败无残留；业务失败跳过 DB 校验；DB 校验失败仍清理；双重失败保留主因；单独清理失败使测试失败。参数化并行调用互不清理对方的数据。 |
| P3 · 按业务需求扩展 | 有 PostgreSQL 需求时在相同测试契约上验证方言与类型；有 Redis 数据准备需求时，复用现有容器，按本例键前缀登记和清理。 | 新增后端可复用同一 JUnit 生命周期。原有 MySQL 用例的接入步骤保持简短，普通用例仍只需业务夹具和断言。 |

**首版完成的判断**：团队能在示例模块独立写出“创建用户”和“读取已有用户”两条真实集成测试，成功、失败和并行三种情况下都能解释每条数据由谁创建、何时校验、由谁清理。
