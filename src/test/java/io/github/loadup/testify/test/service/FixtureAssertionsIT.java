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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import io.github.loadup.testify.fixture.FixturePlan;
import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.fixture.RowKey;
import io.github.loadup.testify.starter.TestifyTest;
import io.github.loadup.testify.test.TestApplication;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@TestifyTest(classes = TestApplication.class)
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class FixtureAssertionsIT {

    @Test
    void distinguishesMissingAmbiguousAndUnreadableRows(FixtureSession db) {
        String name = UUID.randomUUID().toString();
        RowKey first = newUserKey();
        RowKey second = newUserKey();
        RowKey missing = newUserKey();
        db.given(
                label -> FixturePlan.of(
                        label,
                        insert(first, Map.of("user_name", label)),
                        insert(second, Map.of("user_name", label)),
                        reserve(missing)),
                name);

        assertThatThrownBy(() -> db.assertNow().expect(missing, "email", null))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(missing + ".email")
                .hasMessageContaining("found 0 rows");
        assertThatThrownBy(() -> db.assertNow().expect(RowKey.of("users", "user_name", name), "email", null))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("found multiple rows");
        assertThatThrownBy(() -> db.assertNow().expect(first, "unknown_column", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(first + ".unknown_column");
    }

    @Test
    void distinguishesSqlNullJsonNullInvalidJsonAndTrailingTokens(FixtureSession db) {
        RowKey row = newUserKey();
        db.given(key -> FixturePlan.of(key, insert(key, Map.of("user_name", "null", "status", "invalid"))), row);

        db.assertNow().expect(row, "email", null);
        db.expectJson(row, "user_name", JsonMapper.builder().build().readTree("null"));
        assertThatThrownBy(() -> db.assertNow().expectJson(row, "email", "null"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("SQL NULL");
        assertThatThrownBy(() -> db.assertNow().expectJson(row, "status", "{}"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Invalid JSON");
        assertThatThrownBy(() -> db.expectJson(row, "user_name", "{} []")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsInvalidExpectationArgumentsAtRegistration(FixtureSession db) {
        RowKey row = db.given(key -> FixturePlan.of(key, reserve(key)), newUserKey());
        assertThatThrownBy(() -> db.eventually(Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout");
        assertThatThrownBy(() -> db.expectTime(row, "created_at", LocalDateTime.MIN, Duration.ofNanos(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tolerance");
        assertThatThrownBy(() -> db.expect(row, "bad column", "value"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("identifier");
    }

    private static RowKey newUserKey() {
        return RowKey.of("users", "user_id", UUID.randomUUID().toString());
    }
}
