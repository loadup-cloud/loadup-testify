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
import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import io.github.loadup.testify.fixture.FixturePlan;
import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.fixture.RowKey;
import io.github.loadup.testify.fixture.TestifyFixture;
import io.github.loadup.testify.starter.TestifyTest;
import io.github.loadup.testify.test.TestApplication;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PGobject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** PostgreSQL-specific fixture assertions backed by the PostgreSQL Testcontainer. */
@TestifyTest(
        classes = TestApplication.class,
        properties = {
            "spring.sql.init.schema-locations=classpath:schema-postgresql.sql",
            "loadup.testcontainers.mysql.enabled=false",
            "loadup.testcontainers.postgresql.enabled=true"
        })
@EnableTestContainers(value = ContainerType.POSTGRESQL, reuse = false)
class PostgresFixtureIT {

    private static final OffsetDateTime OCCURRED_AT = OffsetDateTime.parse("2026-12-01T09:30:00.123+05:30");

    private static final TestifyFixture<String, RowKey> COMPOSITE_ROWS = id -> {
        RowKey first = compositeRow("tenant-a", id);
        RowKey second = compositeRow("tenant-b", id);
        return FixturePlan.of(
                first,
                insert(first, Map.of("amount", new BigDecimal("12.340"), "optional_value", "first")),
                insert(second, Map.of("amount", new BigDecimal("56.780"), "optional_value", "second")));
    };

    private static final TestifyFixture<PGobject, RowKey> POSTGRES_VALUES = json -> {
        RowKey row = RowKey.of(
                "postgres_fixture_values", "fixture_key", UUID.randomUUID().toString());
        return FixturePlan.of(
                row,
                insert(
                        row,
                        Map.of(
                                "payload",
                                json,
                                "occurred_at",
                                OCCURRED_AT,
                                "amount",
                                new BigDecimal("1234567890.123"))));
    };

    private static final TestifyFixture<String, String> RESERVED_BUSINESS_KEY =
            key -> FixturePlan.of(key, reserve(RowKey.of("postgres_generated_records", "business_key", key)));

    @Autowired
    private JdbcClient jdbc;

    @Test
    void compositeKeysIsolateRowsWithTheSameLocalKey(FixtureSession db) {
        String id = UUID.randomUUID().toString();
        RowKey first = compositeRow("tenant-a", id);
        RowKey second = compositeRow("tenant-b", id);

        db.given(COMPOSITE_ROWS, id);

        db.expect(first, "amount", new BigDecimal("12.3400"));
        db.expect(first, "optional_value", "first");
        db.expect(second, "amount", new BigDecimal("56.78"));
        db.expect(second, "optional_value", "second");
    }

    @Test
    void comparesJsonbOffsetTimestampNumericAndNullValues(FixtureSession db) throws SQLException {
        var payload = new PGobject();
        payload.setType("jsonb");
        payload.setValue("{\"ready\":true,\"steps\":[1,2]}");
        RowKey row = db.given(POSTGRES_VALUES, payload);

        db.expectJson(row, "payload", Map.of("steps", List.of(1, 2), "ready", true));
        db.expectTime(row, "occurred_at", OCCURRED_AT, Duration.ofNanos(1));
        db.expect(row, "amount", new BigDecimal("1234567890.1230"));
        db.expect(row, "optional_value", null);
    }

    @Test
    void reservedBusinessKeyCanBeCreatedWithADatabaseGeneratedId(FixtureSession db) {
        String key = UUID.randomUUID().toString();
        db.given(RESERVED_BUSINESS_KEY, key);

        Long generatedId = jdbc.sql(
                        "INSERT INTO postgres_generated_records (business_key, payload) VALUES (?, ?) RETURNING id")
                .params(key, "created by application")
                .query(Long.class)
                .single();

        assertThat(generatedId).isPositive();
        db.expect(RowKey.of("postgres_generated_records", "business_key", key), "id", generatedId);
    }

    private static RowKey compositeRow(String tenant, String id) {
        return RowKey.of("postgres_composite_fixture", Map.of("tenant_key", tenant, "record_key", id));
    }
}
