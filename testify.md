# Testify 实施路线

面向消费模块的入口为单个 `loadup-testify-spring-boot-starter`。用例通过 Java 夹具计划描述按键准备的数据，框架管理事务、数据库断言和清理。

| 阶段 | 状态 |
| --- | --- |
| P1 | MySQL 上验证创建、查询、并行隔离与失败清理。 |
| P2 | 支持复合键、父子表批量事务与异步断言。UPMS 创建和查询用户试点已在 PostgreSQL 上验证。 |
| 后续 | 统一迁移 Pay 的旧持久化用例，并按业务需求扩展后端。 |

- [接入手册](README.md)
- [架构与执行流程](ARCHITECTURE.md)
- [方案与实施记录](testify-design.md)
