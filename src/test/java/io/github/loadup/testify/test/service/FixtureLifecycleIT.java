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
import static io.github.loadup.testify.fixture.FixturePlan.reserve;
import static io.github.loadup.testify.test.service.UserFixture.EXISTING_USER;
import static io.github.loadup.testify.test.service.UserFixture.NEW_USER;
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
import io.github.loadup.testify.test.model.User;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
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
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@TestifyTest(classes = TestApplication.class)
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class FixtureLifecycleIT {

    private static final LocalDateTime COLUMN_TIME = LocalDateTime.of(2026, 11, 30, 9, 30, 0, 123_000_000);

    private static final TestifyFixture<String, RowKey> COLUMN_VALUES = id -> {
        RowKey row = RowKey.of("fixture_column_values", "id", id);
        return FixturePlan.of(
                row,
                insert(
                        row,
                        Map.of(
                                "label",
                                "0012",
                                "amount",
                                new BigDecimal("12.30"),
                                "occurred_at",
                                COLUMN_TIME,
                                "payload",
                                "{\"ready\":true,\"steps\":[1,2]}")));
    };

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private DataSourceTransactionManager transactionManager;

    @Test
    void parallelInvocationsCleanOnlyTheirOwnRows() {
        String sentinel = UUID.randomUUID().toString();
        jdbc.sql("INSERT INTO users (user_id, user_name) VALUES (?, ?)")
                .params(sentinel, "Sentinel")
                .update();
        try {
            TestExecutionSummary result = run(ParallelCases.class, true);

            assertThat(result.getFailures()).isEmpty();
            assertThat(result.getTestsSucceededCount()).isEqualTo(2);
            assertThat(ParallelCases.ids).hasSize(2).doesNotHaveDuplicates();
            assertThat(ParallelCases.ids)
                    .allSatisfy(id -> assertThat(rowCount(id)).isZero());
            assertThat(rowCount(sentinel)).isEqualTo(1);
        } finally {
            jdbc.sql("DELETE FROM users WHERE user_id = ?").param(sentinel).update();
        }
    }

    @Test
    void reserveReplacesStaleBusinessRowsButAnImmediateReadDoesNotClaimItsRow() {
        String owned = ReadOnlyCase.OWNED;
        String external = ReadOnlyCase.EXTERNAL;
        try {
            jdbc.sql("INSERT INTO users (user_id, user_name) VALUES (?, ?), (?, ?)")
                    .params(owned, "Stale", external, "Externally managed")
                    .update();

            TestExecutionSummary result = run(ReadOnlyCase.class, false);
            assertThat(result.getFailures()).isEmpty();
            assertThat(result.getTestsSucceededCount()).isEqualTo(1);
            assertThat(rowCount(owned)).isZero();
            assertThat(rowCount(external)).isEqualTo(1);
        } finally {
            jdbc.sql("DELETE FROM users WHERE user_id IN (?, ?)")
                    .params(owned, external)
                    .update();
        }
    }

    @Test
    void failedTestsStillCleanOwnedRows() {
        TestExecutionSummary result = run(FailedCases.class, false);

        assertThat(result.getTestsFailedCount()).isEqualTo(2);
        List<String> messages = result.getFailures().stream()
                .map(failure -> failure.getException().getMessage())
                .toList();
        assertThat(messages).anyMatch(message -> message.equals("business assertion failed"));
        assertThat(messages).anyMatch(message -> message.contains("expected <PENDING> but was <ACTIVE>"));
        assertThat(FailedCases.ids).hasSize(2);
        assertThat(FailedCases.ids).allSatisfy(id -> assertThat(rowCount(id)).isZero());
    }

    @Test
    void comparesMysqlValuesAndReportsMismatches() {
        TestExecutionSummary result = run(ColumnCases.class, false);

        assertThat(result.getTestsSucceededCount()).isEqualTo(1);
        assertThat(result.getTestsFailedCount()).isEqualTo(3);
        assertThat(result.getFailures().stream()
                        .map(failure -> failure.getException().getMessage()))
                .anyMatch(message -> message.contains(".label expected <12> but was <0012>"))
                .anyMatch(message -> message.contains(".occurred_at") && message.contains("exceeds tolerance"))
                .anyMatch(message -> message.contains(".payload") && message.contains("JSON structure differs"));
    }

    @Test
    void immediateChecksSeeTheCurrentTransaction(FixtureSession db) {
        String id = UUID.randomUUID().toString();
        RowKey row = RowKey.of("users", "user_id", id);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.sql("INSERT INTO users (user_id, user_name) VALUES (?, ?)")
                    .params(id, "Uncommitted")
                    .update();

            db.assertNow().expect(row, "user_name", "Uncommitted");
            assertThatThrownBy(() -> db.assertNow().expect(row, "user_name", "Different"))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("expected <Different> but was <Uncommitted>");
        });

        assertThat(rowCount(id)).isZero();
    }

    @Test
    void rejectsDuplicateOperationsBeforeAnyPreclean(FixtureSession db) {
        String id = UUID.randomUUID().toString();
        RowKey row = RowKey.of("users", "user_id", id);
        jdbc.sql("INSERT INTO users (user_id, user_name) VALUES (?, ?)")
                .params(id, "Sentinel")
                .update();
        try {
            assertThatThrownBy(() -> db.given(
                            key -> FixturePlan.of(key, insert(key, Map.of("user_name", "Replacement")), reserve(key)),
                            row))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Fixture row already registered");
            assertThat(rowCount(id)).isEqualTo(1);
        } finally {
            jdbc.sql("DELETE FROM users WHERE user_id = ?").param(id).update();
        }
    }

    private TestExecutionSummary run(Class<?> testClass, boolean parallel) {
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

    private long rowCount(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM users WHERE user_id = ?")
                .param(id)
                .query(Long.class)
                .single();
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    static class ReadOnlyCase {
        static final String OWNED = UUID.randomUUID().toString();
        static final String EXTERNAL = UUID.randomUUID().toString();

        @Autowired
        private JdbcClient jdbc;

        @Test
        void replaceReservedRowAndReadExternalRow(FixtureSession db) {
            RowKey row = RowKey.of("users", "user_id", OWNED);
            db.given(key -> FixturePlan.of(key, reserve(key)), row);
            jdbc.sql("INSERT INTO users (user_id, user_name) VALUES (?, ?)")
                    .params(OWNED, "Replacement")
                    .update();
            db.expect(row, "user_name", "Replacement");
            db.assertNow().expect(RowKey.of("users", "user_id", EXTERNAL), "user_name", "Externally managed");
        }
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    @Execution(ExecutionMode.CONCURRENT)
    static class ParallelCases {
        private static final ConcurrentLinkedQueue<String> ids = new ConcurrentLinkedQueue<>();
        private static final CyclicBarrier bothRowsCommitted = new CyclicBarrier(2);

        @ParameterizedTest
        @ValueSource(strings = {"Ada", "Grace"})
        void insertAndReadConcurrently(String name, FixtureSession db) throws Exception {
            User user = db.given(EXISTING_USER, name);
            ids.add(user.getUserId());

            bothRowsCommitted.await(10, TimeUnit.SECONDS);

            db.expect(UserFixture.row(user), "status", "ACTIVE");
        }
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    static class ColumnCases {

        @Test
        void comparesTypedValues(FixtureSession db) {
            RowKey row = db.given(COLUMN_VALUES, UUID.randomUUID().toString());
            db.expect(row, "label", "0012");
            db.expect(row, "amount", new BigDecimal("12.300"));
            db.expectTime(row, "occurred_at", COLUMN_TIME.plusNanos(250_000), Duration.ofNanos(250_000));
            db.expectJson(row, "payload", "{ \"steps\": [1, 2], \"ready\": true }");
            db.expectJson(row, "payload", Map.of("ready", true, "steps", List.of(1L, 2L)));
        }

        @Test
        void stringsAreNotCoercedToNumbers(FixtureSession db) {
            db.expect(db.given(COLUMN_VALUES, UUID.randomUUID().toString()), "label", 12);
        }

        @Test
        void rejectsTimesOutsideTolerance(FixtureSession db) {
            db.expectTime(
                    db.given(COLUMN_VALUES, UUID.randomUUID().toString()),
                    "occurred_at",
                    COLUMN_TIME.minusNanos(250_000),
                    Duration.ofNanos(249_999));
        }

        @Test
        void detectsChangedJsonArrayOrder(FixtureSession db) {
            db.expectJson(
                    db.given(COLUMN_VALUES, UUID.randomUUID().toString()),
                    "payload",
                    Map.of("ready", true, "steps", List.of(2, 1)));
        }
    }

    @Disabled("Executed by the enclosing lifecycle test")
    @TestifyTest(classes = TestApplication.class)
    @EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
    static class FailedCases {
        private static final ConcurrentLinkedQueue<String> ids = new ConcurrentLinkedQueue<>();

        @Autowired
        private UserService userService;

        @Test
        void businessAssertionFails(FixtureSession db) {
            User user = db.given(NEW_USER, "Ada");
            ids.add(user.getUserId());
            userService.createUser(user);
            db.expect(UserFixture.row(user), "status", "PENDING");

            throw new AssertionError("business assertion failed");
        }

        @Test
        void databaseAssertionFails(FixtureSession db) {
            User user = db.given(EXISTING_USER, "Grace");
            ids.add(user.getUserId());

            db.expect(UserFixture.row(user), "status", "PENDING");
        }
    }
}
