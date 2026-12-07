/*
 * Copyright (C) 2025-2026 LoadUp Cloud
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.loadup.testify.test.service;

import static io.github.loadup.testify.fixture.FixturePlan.insert;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import io.github.loadup.testify.fixture.FixturePlan;
import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.fixture.RowKey;
import io.github.loadup.testify.fixture.TestifyFixture;
import io.github.loadup.testify.starter.TestifyTest;
import io.github.loadup.testify.test.TestApplication;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@TestifyTest(classes = TestApplication.class)
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class FixtureRelationsIT {

    private static final String TENANT_PREFIX = UUID.randomUUID().toString();
    private static final String DEPARTMENT_ID = "engineering";
    private static final String MEMBER_ID = "developer";

    private static final TestifyFixture<DepartmentInput, RowKey> DEPARTMENT = input -> {
        RowKey department =
                RowKey.of("fixture_department", Map.of("tenant_id", input.tenant(), "department_id", DEPARTMENT_ID));
        RowKey member = RowKey.of("fixture_member", Map.of("tenant_id", input.tenant(), "member_id", MEMBER_ID));
        return FixturePlan.of(
                member,
                insert(department, Map.of("name", "Engineering")),
                insert(member, Map.of("department_id", input.memberDepartment(), "status", "PENDING")));
    };

    @Autowired
    private JdbcClient jdbc;

    @Test
    void commitsParentChildDataAndCleansOnlyItsTenantInForeignKeyOrder() {
        String sentinel = tenant("sentinel");
        seed(sentinel);
        // Exercise reverse-order pre-clean as well as final cleanup with foreign keys enabled.
        seed(tenant("grace"));
        try {
            TestExecutionSummary result = run(ParallelCases.class, true);

            assertThat(result.getFailures()).isEmpty();
            assertThat(result.getTestsSucceededCount()).isEqualTo(2);
            for (String name : List.of("ada", "grace")) {
                assertThat(departmentCount(jdbc, tenant(name))).isZero();
                assertThat(memberCount(jdbc, tenant(name))).isZero();
            }
            assertThat(departmentCount(jdbc, sentinel)).isEqualTo(1);
            assertThat(memberCount(jdbc, sentinel)).isEqualTo(1);
        } finally {
            deleteSeed(sentinel);
            deleteSeed(tenant("grace"));
        }
    }

    @Test
    void rollsBackWholePreparationWhenChildInsertFails() {
        TestExecutionSummary result = run(RollbackCase.class, false);

        assertThat(result.getFailures()).isEmpty();
        assertThat(result.getTestsSucceededCount()).isEqualTo(1);
        assertThat(departmentCount(jdbc, tenant("rollback"))).isZero();
        assertThat(memberCount(jdbc, tenant("rollback"))).isZero();
    }

    @Test
    void reportsTimeoutWithLastObservedStatusAndStillCleans() {
        TestExecutionSummary result = run(TimeoutCase.class, false);

        assertThat(result.getFailures())
                .singleElement()
                .satisfies(failure -> assertThat(failure.getException())
                        .isInstanceOf(AssertionError.class)
                        .hasMessageContaining("Timed out after PT0.2S")
                        .hasMessageContaining("expected <ACTIVE> but was <PENDING>")
                        .hasMessageContaining(tenant("timeout")));
        assertThat(departmentCount(jdbc, tenant("timeout"))).isZero();
        assertThat(memberCount(jdbc, tenant("timeout"))).isZero();
    }

    @Test
    void surfacesCleanupErrorsWithoutReplacingThePrimaryFailure() {
        try {
            TestExecutionSummary result = run(CleanupFailureCases.class, false);

            List<Throwable> failures = result.getFailures().stream()
                    .map(TestExecutionSummary.Failure::getException)
                    .toList();
            assertThat(failures).hasSize(2);
            Throwable primary = failures.stream()
                    .filter(failure -> "business assertion failed".equals(failure.getMessage()))
                    .findFirst()
                    .orElseThrow();
            assertThat(primary.getSuppressed())
                    .singleElement()
                    .satisfies(error -> assertThat(error).hasMessage("Testify fixture cleanup failed"));
            assertThat(failures).anySatisfy(error -> assertThat(error).hasMessage("Testify fixture cleanup failed"));
            for (boolean failBody : List.of(true, false)) {
                String tenant = tenant("cleanup-" + failBody);
                assertThat(memberCount(jdbc, tenant)).isEqualTo(1);
                assertThat(departmentCount(jdbc, tenant)).isEqualTo(1);
                assertThat(departmentCount(jdbc, tenant + "-independent")).isZero();
            }
        } finally {
            deleteSeed(tenant("cleanup-true-independent"));
            deleteSeed(tenant("cleanup-false-independent"));
            deleteSeed(tenant("cleanup-true"));
            deleteSeed(tenant("cleanup-false"));
        }
    }

    private void seed(String tenant) {
        jdbc.sql("INSERT INTO fixture_department VALUES (?, ?, ?)")
                .params(tenant, DEPARTMENT_ID, "Seed")
                .update();
        jdbc.sql("INSERT INTO fixture_member VALUES (?, ?, ?, ?)")
                .params(tenant, MEMBER_ID, DEPARTMENT_ID, "SEED")
                .update();
    }

    private void deleteSeed(String tenant) {
        jdbc.sql("DELETE FROM fixture_member WHERE tenant_id = ?").param(tenant).update();
        jdbc.sql("DELETE FROM fixture_department WHERE tenant_id = ?")
                .param(tenant)
                .update();
    }

    private static String tenant(String name) {
        return TENANT_PREFIX + "-" + name;
    }

    private static long departmentCount(JdbcClient jdbc, String tenant) {
        return jdbc.sql("SELECT COUNT(*) FROM fixture_department WHERE tenant_id = ?")
                .param(tenant)
                .query(Long.class)
                .single();
    }

    private static long memberCount(JdbcClient jdbc, String tenant) {
        return jdbc.sql("SELECT COUNT(*) FROM fixture_member WHERE tenant_id = ?")
                .param(tenant)
                .query(Long.class)
                .single();
    }

    private static TestExecutionSummary run(Class<?> testClass, boolean parallel) {
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(testClass))
                // The case classes stay disabled for IDE discovery and run only through this launcher.
                .configurationParameter("junit.jupiter.conditions.deactivate", "org.junit.*DisabledCondition")
                .configurationParameter("junit.jupiter.execution.parallel.enabled", Boolean.toString(parallel))
                .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
                .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "2")
                .build();
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, listener);
        return listener.getSummary();
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    @Execution(ExecutionMode.CONCURRENT)
    static class ParallelCases {
        private static final CyclicBarrier bothPrepared = new CyclicBarrier(2);

        @Autowired
        private JdbcClient jdbc;

        private CompletableFuture<Integer> writer;

        @ParameterizedTest
        @ValueSource(strings = {"ada", "grace"})
        void startsAnIndependentTransactionAfterPreparation(String name, FixtureSession db) throws Exception {
            String tenant = tenant(name);
            RowKey member = db.given(DEPARTMENT, new DepartmentInput(tenant, DEPARTMENT_ID));
            assertThat(jdbc.sql("SELECT status FROM fixture_member WHERE tenant_id = ? AND member_id = ?")
                            .params(tenant, MEMBER_ID)
                            .query(String.class)
                            .single())
                    .isEqualTo("PENDING");
            bothPrepared.await(10, TimeUnit.SECONDS);

            writer = CompletableFuture.supplyAsync(
                    () -> jdbc.sql("UPDATE fixture_member SET status = ? WHERE tenant_id = ? AND member_id = ?")
                            .params("ACTIVE", tenant, MEMBER_ID)
                            .update(),
                    CompletableFuture.delayedExecutor(250, TimeUnit.MILLISECONDS));
            db.eventually(Duration.ofSeconds(3)).expect(member, "status", "ACTIVE");
        }

        @AfterEach
        void waitForWriterBeforeCleanup() throws Exception {
            if (writer != null) {
                assertThat(writer.get(5, TimeUnit.SECONDS)).isEqualTo(1);
            }
        }
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    static class RollbackCase {
        @Autowired
        private JdbcClient jdbc;

        @Test
        void parentInsertIsAlreadyRolledBackBeforeCleanup(FixtureSession db) {
            String tenant = tenant("rollback");

            assertThatThrownBy(() -> db.given(DEPARTMENT, new DepartmentInput(tenant, "missing-department")))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Inserting fixture row failed: fixture_member");
            assertThat(departmentCount(jdbc, tenant)).isZero();
            assertThat(memberCount(jdbc, tenant)).isZero();
        }
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    static class TimeoutCase {
        @Test
        void pendingNeverBecomesActive(FixtureSession db) {
            RowKey member = db.given(DEPARTMENT, new DepartmentInput(tenant("timeout"), DEPARTMENT_ID));
            db.eventually(Duration.ofMillis(200)).expect(member, "status", "ACTIVE");
        }
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    static class CleanupFailureCases {
        @Autowired
        private JdbcClient jdbc;

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void unownedChildPreventsParentCleanup(boolean failBody, FixtureSession db) {
            String tenant = tenant("cleanup-" + failBody);
            RowKey independent = RowKey.of(
                    "fixture_department", Map.of("tenant_id", tenant + "-independent", "department_id", DEPARTMENT_ID));
            // Reverse cleanup reaches this unrelated key after the blocked parent.
            db.given(key -> FixturePlan.of(key, insert(key, Map.of("name", "Independent"))), independent);
            db.given(DEPARTMENT, new DepartmentInput(tenant, DEPARTMENT_ID));
            jdbc.sql("INSERT INTO fixture_member VALUES (?, ?, ?, ?)")
                    .params(tenant, "blocker", DEPARTMENT_ID, "ACTIVE")
                    .update();
            if (failBody) {
                throw new AssertionError("business assertion failed");
            }
        }
    }

    private record DepartmentInput(String tenant, String memberDepartment) {}
}
