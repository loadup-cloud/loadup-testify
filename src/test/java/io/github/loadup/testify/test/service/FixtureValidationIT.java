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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import io.github.loadup.testify.fixture.FixturePlan;
import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.fixture.RowKey;
import io.github.loadup.testify.starter.TestifyTest;
import io.github.loadup.testify.test.TestApplication;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@TestifyTest(classes = TestApplication.class)
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class FixtureValidationIT {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void rejectsInvalidInsertPlanBeforePrecleaningAnyRows(FixtureSession db) {
        String firstId = UUID.randomUUID().toString();
        String secondId = UUID.randomUUID().toString();
        RowKey first = RowKey.of("users", "user_id", firstId);
        RowKey second = RowKey.of("users", "user_id", secondId);
        try {
            seed(firstId, "First sentinel");
            seed(secondId, "Second sentinel");
            Map<String, Object> invalidColumns = new LinkedHashMap<>();
            invalidColumns.put("user_name", "Invalid replacement");
            invalidColumns.put("USER_NAME", "Duplicate case-insensitive column");

            assertThatThrownBy(() -> db.given(
                            key -> FixturePlan.of(
                                    key,
                                    insert(first, Map.of("user_name", "Replacement")),
                                    insert(second, invalidColumns)),
                            "unused"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Duplicate fixture insert column");

            assertThat(userName(firstId)).isEqualTo("First sentinel");
            assertThat(userName(secondId)).isEqualTo("Second sentinel");
        } finally {
            delete(firstId);
            delete(secondId);
        }
    }

    @Test
    void rejectsUnownedExpectationAndAlreadyOwnedRowsWithoutChangingThem(FixtureSession db) {
        String id = UUID.randomUUID().toString();
        RowKey key = RowKey.of("users", "user_id", id);
        assertThatThrownBy(() -> db.expect(key, "user_name", "Original"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must be registered first");

        db.given(input -> FixturePlan.of(input, reserve(input)), key);
        seed(id, "Created after reservation");
        assertThatThrownBy(() -> db.given(input -> FixturePlan.of(input, reserve(input)), key))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Fixture row already registered");
        db.expect(key, "user_name", "Created after reservation");
    }

    @Test
    @Transactional
    void rejectsPreparationBeforePlanningInsideAnOuterTransaction(FixtureSession db) {
        assertThatThrownBy(() -> db.given(
                        input -> {
                            throw new AssertionError("Planning should not start inside a test transaction");
                        },
                        "unused"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outer transaction");
    }

    @Test
    void sessionParametersShareRegistrationsOnlyWithinTheInvocation(FixtureSession writer, FixtureSession reader) {
        String id = UUID.randomUUID().toString();
        RowKey row = RowKey.of("users", "user_id", id);
        String data = writer.given(FixturePlan::of, "data without rows");
        assertThat(data).isEqualTo("data without rows");
        writer.given(key -> FixturePlan.of(key, insert(key, Map.of("user_name", "Shared"))), row);
        reader.expect(row, "user_name", "Shared");
    }

    private void seed(String id, String name) {
        jdbc.sql("INSERT INTO users (user_id, user_name) VALUES (?, ?)")
                .params(id, name)
                .update();
    }

    private String userName(String id) {
        return jdbc.sql("SELECT user_name FROM users WHERE user_id = ?")
                .param(id)
                .query(String.class)
                .single();
    }

    private void delete(String id) {
        jdbc.sql("DELETE FROM users WHERE user_id = ?").param(id).update();
    }
}
