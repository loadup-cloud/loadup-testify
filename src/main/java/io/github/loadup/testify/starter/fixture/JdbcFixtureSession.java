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

package io.github.loadup.testify.starter.fixture;

import io.github.loadup.testify.fixture.FixtureExpectations;
import io.github.loadup.testify.fixture.FixturePlan;
import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.fixture.RowKey;
import io.github.loadup.testify.fixture.TestifyFixture;
import java.time.Duration;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

final class JdbcFixtureSession implements FixtureSession {

    private static final RowMapper<Object> JDBC_VALUE = (rs, index) -> rs.getObject(1);
    private static final long POLL_INTERVAL_NANOS = Duration.ofMillis(50).toNanos();

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final LinkedHashSet<RowKey> owned = new LinkedHashSet<>();
    private final List<Expectation> expectations = new ArrayList<>();

    JdbcFixtureSession(JdbcClient jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // Avoid MySQL gap locks on missing keys during concurrent pre-clean and insert batches.
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public <I, T> T given(TestifyFixture<I, T> fixture, I input) {
        requireNoTestTransaction();
        FixturePlan<T> plan = Objects.requireNonNull(fixture.plan(input), "Fixture plan");
        var keys = new LinkedHashSet<RowKey>();
        var inserts = new ArrayList<Insert>();
        for (FixturePlan.Operation operation : plan.operations()) {
            RowKey row = operation.key();
            if (owned.contains(row) || !keys.add(row)) {
                throw new IllegalArgumentException("Fixture row already registered: " + row);
            }
            if (operation instanceof FixturePlan.Insert insert) {
                inserts.add(planInsert(insert));
            }
        }

        if (!keys.isEmpty()) {
            owned.addAll(keys);
            transaction.executeWithoutResult(status -> {
                keys.reversed().forEach(row -> delete(row, "Pre-cleaning"));
                inserts.forEach(this::executeInsert);
            });
        }
        return plan.data();
    }

    @Override
    public FixtureExpectations assertNow() {
        return new ColumnExpectations(Duration.ZERO, 0, this::verify);
    }

    @Override
    public FixtureExpectations eventually(Duration timeout) {
        Objects.requireNonNull(timeout, "Database assertion timeout");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("Database assertion timeout must not be negative: " + timeout);
        }
        return new ColumnExpectations(timeout, timeout.toNanos(), expectation -> {
            requireOwned(expectation.row());
            expectations.add(expectation);
        });
    }

    void verifyExpectations() {
        for (Expectation expectation : expectations) {
            verify(expectation);
        }
    }

    private void verify(Expectation expectation) {
        long started = System.nanoTime();
        String mismatch = compareColumn(expectation);
        long remaining = expectation.timeoutNanos() - (System.nanoTime() - started);
        while (mismatch != null && remaining > 0) {
            try {
                Thread.sleep(Duration.ofNanos(Math.min(remaining, POLL_INTERVAL_NANOS)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for " + expectation.path(), e);
            }

            if (System.nanoTime() - started >= expectation.timeoutNanos()) {
                break;
            }
            mismatch = compareColumn(expectation);
            remaining = expectation.timeoutNanos() - (System.nanoTime() - started);
        }
        if (mismatch != null) {
            if (!expectation.timeout().isZero()) {
                mismatch = "Timed out after " + expectation.timeout() + ": " + mismatch;
            }
            throw new AssertionError(mismatch);
        }
    }

    private String compareColumn(Expectation expectation) {
        RowKey row = expectation.row();
        String path = expectation.path();
        List<Object> actual;
        try {
            actual = jdbc.sql("SELECT " + expectation.column() + from(row) + " LIMIT 2")
                    .params(new ArrayList<>(row.criteria().values()))
                    .query(expectation.reader())
                    .list();
        } catch (RuntimeException e) {
            throw new IllegalStateException("Reading fixture expectation failed: " + path, e);
        }
        if (actual.isEmpty()) {
            return "Expected exactly one fixture row for " + path + ", found 0 rows";
        }
        if (actual.size() > 1) {
            throw new AssertionError("Expected exactly one fixture row for " + path + ", found multiple rows");
        }
        MatchResult match = expectation.comparison().apply(actual.getFirst());
        if (match.isPassed()) {
            return null;
        }
        String details = match.message() == null ? "" : " (" + match.message() + ")";
        return path + " expected <" + match.expected() + "> but was <" + match.actual() + ">" + details;
    }

    void clean() {
        IllegalStateException failure = null;
        for (RowKey row : owned.reversed()) {
            try {
                transaction.executeWithoutResult(status -> delete(row, "Cleaning"));
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = new IllegalStateException("Testify fixture cleanup failed", e);
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private Insert planInsert(FixturePlan.Insert fixture) {
        RowKey row = fixture.key();
        Map<String, Object> values = new LinkedHashMap<>(row.criteria());
        var columnNames = new HashSet<String>();
        values.keySet().forEach(column -> columnNames.add(column.toLowerCase(Locale.ROOT)));
        fixture.columns().forEach((column, value) -> {
            RowKey.requireIdentifier(column);
            if (!columnNames.add(column.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate fixture insert column " + column + ": " + row);
            }
            values.put(column, value);
        });

        String placeholders = String.join(", ", Collections.nCopies(values.size(), "?"));
        String sql = "INSERT INTO " + row.table() + " (" + String.join(", ", values.keySet()) + ") VALUES ("
                + placeholders + ")";
        return new Insert(row, sql, new ArrayList<>(values.values()));
    }

    private void executeInsert(Insert insert) {
        try {
            jdbc.sql(insert.sql()).params(insert.params()).update();
        } catch (RuntimeException e) {
            throw new IllegalStateException("Inserting fixture row failed: " + insert.row(), e);
        }
    }

    private void delete(RowKey row, String phase) {
        try {
            jdbc.sql("DELETE" + from(row))
                    .params(new ArrayList<>(row.criteria().values()))
                    .update();
        } catch (RuntimeException e) {
            throw new IllegalStateException(phase + " fixture row failed: " + row, e);
        }
    }

    private String from(RowKey row) {
        String predicate =
                row.criteria().keySet().stream().map(column -> column + " = ?").collect(Collectors.joining(" AND "));
        return " FROM " + row.table() + " WHERE " + predicate;
    }

    private void requireOwned(RowKey row) {
        if (!owned.contains(row)) {
            throw new IllegalArgumentException("Fixture row must be registered first: " + row);
        }
    }

    private void requireNoTestTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Testify fixtures require a test without an outer transaction");
        }
    }

    private final class ColumnExpectations implements FixtureExpectations {

        private final Duration timeout;
        private final long timeoutNanos;
        private final Consumer<Expectation> onExpectation;

        private ColumnExpectations(Duration timeout, long timeoutNanos, Consumer<Expectation> onExpectation) {
            this.timeout = timeout;
            this.timeoutNanos = timeoutNanos;
            this.onExpectation = onExpectation;
        }

        @Override
        public void expect(RowKey row, String column, Object expected) {
            add(row, column, JDBC_VALUE, ColumnComparisons.equalTo(expected));
        }

        @Override
        public void expectTime(RowKey row, String column, Temporal expected, Duration tolerance) {
            add(row, column, JDBC_VALUE, ColumnComparisons.within(expected, tolerance));
        }

        @Override
        public void expectJson(RowKey row, String column, Object expected) {
            add(row, column, (rs, index) -> rs.getString(1), ColumnComparisons.sameJson(expected));
        }

        private void add(
                RowKey row, String column, RowMapper<Object> reader, Function<Object, MatchResult> comparison) {
            onExpectation.accept(
                    new Expectation(row, RowKey.requireIdentifier(column), reader, comparison, timeout, timeoutNanos));
        }
    }

    private record Insert(RowKey row, String sql, List<Object> params) {}

    private record Expectation(
            RowKey row,
            String column,
            RowMapper<Object> reader,
            Function<Object, MatchResult> comparison,
            Duration timeout,
            long timeoutNanos) {

        private String path() {
            return row + "." + column;
        }
    }
}
