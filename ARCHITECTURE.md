# Testify 架构

Testify 以 JUnit 测试调用为数据隔离单位。业务夹具描述数据，JUnit 扩展建立用例会话，JDBC 执行器掌握准备事务和清理。测试方法直接调用被测业务。Spring Boot 提供应用上下文，容器与数据库结构由消费工程配置。

## 制品与包边界

Testify 发布一个 `io.github.loadup-cloud:loadup-testify` JAR。夹具契约和运行实现具有相同的消费入口和发布周期，由 Java 包区分职责。源码示例与集成测试放在测试源集。POM 导入 Framework BOM 管理 LoadUp 依赖。

```mermaid
flowchart LR
    Consumer["消费项目的测试"]
    Samples["src/test：示例与回归"]
    subgraph Starter["loadup-testify"]
        API["fixture：计划、键和断言契约"]
        Runtime["starter：JUnit 扩展、JDBC 会话和比较"]
        Runtime --> API
    end
    Boot["Spring Boot Test 和 Spring JDBC"]
    JUnit["JUnit Jupiter"]
    Containers["LoadUp Testcontainers"]
    Database[("测试数据库")]

    Consumer --> API
    Consumer --> Runtime
    Samples --> Runtime
    Consumer --> Containers
    Samples --> Containers
    Runtime --> Boot
    Runtime --> JUnit
    Boot --> Database
    Containers --> Database
```

| 位置 | 职责 |
| --- | --- |
| `io.github.loadup.testify.fixture` | Java 标准库定义的 `TestifyFixture`、`FixturePlan`、`RowKey`、`FixtureSession` 和 `FixtureExpectations`。 |
| `io.github.loadup.testify.starter` | `@TestifyTest`、会话解析、计划执行、字段比较、异步校验和清理。 |
| `src/test` | MySQL、PostgreSQL 和 H2 集成测试、示例服务及建表脚本。消费工程自选容器和 JDBC 驱动。 |

## 装配和会话

`@TestifyTest` 组合 `@SpringBootTest` 和 `TestifyExtension`。`ParameterResolver` 为测试方法的 `FixtureSession` 参数取出或创建会话，保存于本次调用的 `ExtensionContext.Store`。普通测试和参数化测试的每次调用各有独立的登记集合和期望列表。

会话从 Spring 上下文解析 `JdbcClient`、`DataSource` 和 `DataSourceTransactionManager`，并检查事务管理器的数据源与选中的数据源一致。应用的 JDBC Bean 负责连接和 SQL 执行。Testify 使用消费工程选定的数据库和 schema。

## 六步执行流程

```mermaid
sequenceDiagram
    participant J as JUnit Jupiter
    participant X as TestifyExtension
    participant T as 测试方法
    participant F as 业务夹具
    participant S as JdbcFixtureSession
    participant B as 被测业务
    participant D as 数据库

    J->>X: 解析 FixtureSession
    X-->>T: 返回本次调用的会话
    T->>S: given(fixture, input)
    S->>F: plan(input)
    F-->>S: 业务数据和有序操作
    S->>S: 校验整份计划并登记键
    S->>D: 1. 逆序预清理 insert 和 reserve 的键
    S->>D: 2. 正序执行 insert 并提交准备事务
    S-->>T: 返回业务数据
    T->>B: 3. 调用业务
    B-->>T: 业务结果
    T->>T: 4. 校验返回值或预期异常
    T->>S: 登记数据库期望
    J->>X: afterTestExecution
    opt 测试方法成功
        X->>S: 5. 验证已登记的期望
        S->>D: 立即读取或按上限轮询
    end
    J->>X: afterEach
    X->>S: 6. 清理并移除会话
    S->>D: 逆序按键删除
```

## 计划、事务与范围

- `plan(I)` 描述测试输入和操作顺序。`insert` 写入列值。`reserve` 将业务负责写入的键纳入预清理和最终清理。
- 执行前验证标识符、键、重复登记以及列冲突。键必须包含至少一个非空等值条件。SQL 值使用参数绑定。
- 计划以父表、子表的依赖顺序提供。准备在一个新的 READ COMMITTED 事务中逆序预清理，正序写入，再提交。任一写入失败会回滚整个准备事务。表间关系由计划顺序和应用校验维护，不依赖外键。
- 业务调用在准备事务提交后开始，由应用管理自己的事务。夹具准备遇到外层测试事务时立即失败。异步任务读取已提交数据。
- 最终清理按登记逆序执行。每个键在独立事务中删除，一个键失败后仍会尝试后续键。框架只处理已登记的键。
- 同一容器可运行多个用例。隔离要求各用例拥有各自的唯一键。进程被强制终止时，由专用测试数据库或容器的生命周期回收剩余数据。

## 断言与失败分支

```mermaid
flowchart TD
    A["构建并预检计划"] --> B{"通过预检"}
    B -- 否 --> C["报告计划错误"]
    B -- 是 --> D["登记键并执行准备事务"]
    D --> E{"准备成功"}
    E -- 否 --> F["回滚并报告准备错误"]
    E -- 是 --> G["执行业务与 Java 断言"]
    G --> H{"测试方法成功"}
    H -- 是 --> I["执行已登记的数据库断言"]
    H -- 否 --> J["跳过数据库断言"]
    C --> K["清理此前已登记的键"]
    F --> K
    I --> K
    J --> K
    K --> L{"清理失败"}
    L -- 否 --> M["返回原测试结果"]
    L -- 是 --> N{"已有失败"}
    N -- 是 --> O["保留主异常并附加清理异常"]
    N -- 否 --> P["报告清理失败"]
```

数据库期望按登记顺序执行，每次查询按完整键定位单行。缺行与字段不符可以轮询，多行命中或 SQL 错误立即失败。轮询使用单调时钟限定各条断言的等待时间，单次 JDBC 请求时限由数据源控制。数字、时间和 JSON 比较策略在 Starter 内部。数据库断言失败同样会进入清理。

需要在业务读取快照内检验中间状态时，`assertNow()` 直接使用当前线程绑定的 JDBC 连接做单次查询。即时断言与延迟断言共享字段比较和唯一行校验。即时断言无需登记生命周期归属，由调用方负责数据准备与清理。

## 验证入口

- `FixturePlanTest` 验证键与计划的输入校验及不可变快照。
- MySQL 套件覆盖 Service 调用、单键与复合键、事务回滚、并行隔离、异步断言、预清理及失败收尾。
- `PostgresFixtureIT` 覆盖复合键、按业务键预留数据库生成的记录，以及 JSONB、带时区时间、数值和 SQL NULL。
- `FixtureEntryPointsIT` 和 `MockMvcFixtureIT` 使用应用自配的 H2 数据源，验证 Facade、随机端口 HTTP 和 MockMvc 接入。`SessionConfigurationIT` 验证请求夹具时会拒绝数据源不匹配的事务管理器。
- UPMS 消费试点在 PostgreSQL 18 上验证创建和查询部门下用户。
- Pay 消费试点在 PostgreSQL 18 上验证 Payment、Acquire 和 Realtime 的按键即时断言。

接入和运行命令见 [README](README.md)。

测试源集在 JUnit 中调用 ModuleBoundaries.check("io.github.loadup.modules.gotone") 检查生产包。传入实际业务根包。规则覆盖领域反向依赖、应用访问远端 HTTP 契约、服务直连基础设施及跨域实现依赖。Testify 只在 test scope 引入。

规则检查整个 `app` 包及其子包。只有直接标注 `@AutoConfiguration` 的类可以引用本模块同一 JAR 或同一编译输出目录下的 `infrastructure`。无法确认来源时拒绝该依赖。跨业务调用应使用公开契约，禁止引用其他业务的 `app`、`domain`、`adapter`、`web` 和 `infrastructure`。共享类型 `io.github.loadup.commons.domain` 不属于业务领域实现。

### 架构依赖检查

公共规则工厂的公开类型引用 ArchUnit，因此 Testify 显式以 compile 作用域声明 ArchUnit，避免父 BOM 的 test 作用域使主代码编译失败。业务工程仅在 test 作用域引入 Testify。ModuleBoundariesTest 选择生产包根，交付前检查运行时依赖树与应用包。
