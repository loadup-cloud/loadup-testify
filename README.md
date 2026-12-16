# LoadUp Testify

Testify 为 Spring Boot 集成测试管理用例级数据库夹具。测试代码调用真实 Service、Facade 或 HTTP 入口，并用 Java 写断言。Testify 负责按键准备数据、提交事务、验证数据库期望和清理。

## 1. 添加测试依赖

示例使用 Java 25 和 Spring Boot 4.2。消费项目通过 Boot 父 POM 或 BOM 管理 Spring 与 JDBC 驱动版本。LoadUp 制品版本按项目依赖管理配置，以下使用当前仓库的快照坐标。

```xml
<dependencies>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-test</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>io.github.loadup-cloud</groupId>
        <artifactId>loadup-testify</artifactId>
        <version>0.0.1-SNAPSHOT</version>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>io.github.loadup-cloud</groupId>
        <artifactId>loadup-components-testcontainers</artifactId>
        <version>0.0.1-SNAPSHOT</version>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>com.mysql</groupId>
        <artifactId>mysql-connector-j</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

PostgreSQL 项目改用 `org.postgresql:postgresql` 和 `ContainerType.POSTGRESQL`。本地从相邻源码接入时，在 Testify 根目录安装 Starter。

```bash
mvnd -B -ntp -T 1 clean install -DskipTests
```

## 2. 准备测试上下文

1. 在测试类上添加 `@TestifyTest(classes = TestApplication.class)`。将 `TestApplication` 替换为项目的 Boot 启动类或测试配置入口。
2. 使用 `@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)` 启动容器。已有专用测试数据库的工程也可以由自己的测试配置提供连接。
3. 在测试资源中启动应用已有迁移，或用测试 profile 配置 `spring.sql.init.mode=always` 与 `spring.sql.init.schema-locations`。Testify 的表名、列名对应应用实际表结构。
4. 确保上下文能解析业务使用的 `DataSource`、`JdbcClient` 以及绑定同一数据源的 `DataSourceTransactionManager`。由 Boot 或工程装配。使用夹具准备的测试方法应在外层事务之外执行。

示例的 SQL 初始化配置放在 `src/test/resources/application-test.yml`。使用这份配置时，通过 `@ActiveProfiles("test")` 或项目已有方式激活 `test` profile。

```yaml
spring:
  sql:
    init:
      mode: always
      schema-locations: classpath:schema.sql
```

## 3. 编写夹具和用例

在 `src/test/java` 声明模块自己的夹具。每个 `TestifyFixture<I, T>` 实现 `plan(I)`，返回业务数据和一份按父表、子表排序的计划。可以用实现类、Lambda 或方法引用。

| 计划操作 | 用途 |
| --- | --- |
| `FixturePlan.insert(key, columns)` | 由框架预置一行。键列由 `RowKey` 提供，其他列放入 `columns`。 |
| `FixturePlan.reserve(key)` | 登记将由业务创建的行。框架在准备时清除该键的残留，在测试结束时按键收尾。 |
| `FixturePlan.of(data, operations...)` | 将有序计划与测试要使用的业务数据一起返回。 |

下面以示例模块的服务和模型为背景。为创建用例预留用户编号，为查询用例准备一行用户。

```java
static final TestifyFixture<String, User> NEW_USER = name -> {
    String id = UUID.randomUUID().toString();
    User user = new User(id, name, id + "@example.test");
    return FixturePlan.of(user, FixturePlan.reserve(userKey(user)));
};

static final TestifyFixture<String, User> EXISTING_USER = name -> {
    String id = UUID.randomUUID().toString();
    User user = new User(id, name, id + "@example.test");
    return FixturePlan.of(user, FixturePlan.insert(userKey(user), Map.of(
            "user_name", name,
            "email", user.getEmail(),
            "status", "ACTIVE",
            "created_at", user.getCreatedAt())));
};

static RowKey userKey(User user) {
    return RowKey.of("users", "user_id", user.getUserId());
}
```

测试方法通过参数接收 `FixtureSession`。调用 `db.given` 后，框架验证整个计划，并在一个事务内逆序预清理、正序插入。事务提交后才返回业务数据。

```java
@TestifyTest(classes = TestApplication.class)
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class UserServiceIT {

    @Autowired
    private UserService userService;

    @Test
    void createsAnActiveUser(FixtureSession db) {
        User input = db.given(NEW_USER, "Grace");

        User saved = userService.createUser(input);

        assertThat(saved.getUserId()).isEqualTo(input.getUserId());
        db.expect(userKey(input), "status", "ACTIVE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ada", "Grace"})
    void readsAnExistingUser(String name, FixtureSession db) {
        User existing = db.given(EXISTING_USER, name);

        User found = userService.getUserById(existing.getUserId());

        assertThat(found.getUserName()).isEqualTo(name);
    }
}
```

同一方法多组输入可使用 JUnit 参数源，`FixtureSession` 放在数据参数之后。完整类与 imports 可参照 [用户夹具](src/test/java/io/github/loadup/testify/test/service/UserFixture.java) 和 [用户集成测试](src/test/java/io/github/loadup/testify/test/service/UserServiceIT.java)。

## 4. 复合键、父子表与数据库断言

使用 `RowKey.of("members", Map.of("tenant_id", tenantId, "member_id", memberId))` 声明复合键。所有键列共同限定准备、断言和清理的范围。多个表在同一计划中按父表、子表排列。若数据库生成了主键，提前以本例专属的用户名、请求号等唯一业务键声明 `reserve`。

例如，下面的计划把部门和成员作为一组提交，并将成员键返回给测试。

```java
TestifyFixture<String, RowKey> departmentWithMember = tenantId -> {
    RowKey department = RowKey.of("fixture_department", Map.of(
            "tenant_id", tenantId, "department_id", "engineering"));
    RowKey member = RowKey.of("fixture_member", Map.of(
            "tenant_id", tenantId, "member_id", "developer"));
    return FixturePlan.of(
            member,
            FixturePlan.insert(department, Map.of("name", "Engineering")),
            FixturePlan.insert(member, Map.of("department_id", "engineering", "status", "PENDING")));
};

RowKey member = db.given(departmentWithMember, UUID.randomUUID().toString());
db.expect(member, "status", "PENDING");
```

数据库期望只接受本次用例已经登记的键，校验发生在测试方法成功返回后。响应、异常、Mock 交互等断言可直接使用 AssertJ、JUnit 或 Mockito。

```java
db.expect(row, "status", "ACTIVE");
db.expect(row, "balance", new BigDecimal("12.30"));
db.expectTime(row, "updated_at", expectedTime, Duration.ofMillis(100));
db.expectJson(row, "payload", Map.of("ready", true, "steps", List.of(1, 2)));
db.eventually(Duration.ofSeconds(3)).expect(row, "status", "PROCESSED");
```

| 调用 | 行为 |
| --- | --- |
| `expect` | 单次读取。数字按数值比较，字符串逐字比较，`null` 匹配 SQL NULL。 |
| `expectTime` | 差值小于或等于非负容差即通过。本地日期时间使用 `LocalDateTime`，带偏移值按时间点比较。 |
| `expectJson` | 接受 JSON 文本、Map、List 或 JsonNode，比较完整结构。对象键顺序无关，数组顺序参与比较。 |
| `eventually` | 为通过该入口登记的每条期望配置轮询上限。缺行或值不符会重读，SQL 错误或多行命中立即失败。 |

已有代码负责数据准备和清理时，可对业务生成的行使用即时只读断言。例如在 Pay 的读取快照中调用 `db.assertNow().expect(row, "state", "SUCCEEDED")`。该调用只查询一次，使用当前事务，键无需登记。它既不预清理，也不把行加入测试结束时的删除范围。

异步任务若仍会写入本例数据，测试应在最终清理前等待任务完成。测试方法失败时直接进入收尾，Testify 仍会清理已登记的键。

## 5. 运行与排查

在 Testify 根目录运行项目验证。Surefire 执行 `*Test`，Failsafe 执行 `*IT`。集成测试失败或未发现集成测试都会使验证失败。完整验证需要 Java 25，以及能运行 MySQL 和 PostgreSQL 容器的 Docker。

```bash
mvnd -B -ntp -T 1 clean verify
```

只验证使用应用自配 H2 数据源的 Facade、HTTP 和 MockMvc 接入时，无需 Docker。

```bash
mvnd -B -ntp -T 1 clean verify -Dit.test=FixtureEntryPointsIT,MockMvcFixtureIT
```

业务模块沿用自己的 Surefire 或 Failsafe 配置。断言失败会显示表、键、列及期望和实际值。轮询超时保留最后一次差异。若测试同时发生清理异常，JUnit 会将其附加到首个失败。

## 源码导航

同一个 Starter JAR 提供夹具契约和 Spring/JUnit 运行支持。示例服务、容器及测试资源都位于测试源集。

- [总体架构与流程图](ARCHITECTURE.md)
- [夹具接口](src/main/java/io/github/loadup/testify/fixture)
- [父子表事务与异步断言测试](src/test/java/io/github/loadup/testify/test/service/FixtureRelationsIT.java)

测试源集在 JUnit 中调用 ModuleBoundaries.check("io.github.loadup.modules.gotone") 检查生产包。传入实际业务根包。规则覆盖领域反向依赖、应用访问远端 HTTP 契约、服务直连基础设施及跨域实现依赖。Testify 只在 test scope 引入。

规则检查整个 `app` 包及其子包。只有直接标注 `@AutoConfiguration` 的类可以引用本模块同一 JAR 或同一编译输出目录下的 `infrastructure`。无法确认来源时拒绝该依赖。跨业务调用应使用公开契约，禁止引用其他业务的 `app`、`domain`、`adapter`、`web` 和 `infrastructure`。共享类型 `io.github.loadup.commons.domain` 不属于业务领域实现。
