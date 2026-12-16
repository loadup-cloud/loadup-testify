# LoadUp Testify

在 LoadUp 工作区内先读[共享约定](../AGENTS.md)。按[执行与隔离契约](ARCHITECTURE.md)验收。

- 保持单一 loadup-testify JAR。fixture 契约只依赖 Java 标准库，starter 负责 JUnit 会话、计划执行、断言和清理。容器与 schema 由消费工程提供。
- 以一次 JUnit 调用为隔离单位。核对 JdbcClient、DataSource 和事务管理器同源，覆盖准备失败、断言失败、异步等待和清理后的数据隔离。
- 接入手册注明 test scope 并提供可复用场景或断言。架构说明自动配置、会话生命周期和隔离边界。
