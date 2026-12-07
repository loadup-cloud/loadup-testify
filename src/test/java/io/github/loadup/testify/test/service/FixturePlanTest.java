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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.testify.fixture.FixturePlan;
import io.github.loadup.testify.fixture.RowKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FixturePlanTest {

    @Test
    void validatesFixtureKeys() {
        assertThatThrownBy(() -> RowKey.of("schema.users", "user_id", "id"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid fixture SQL identifier");
        assertThatThrownBy(() -> RowKey.of("users", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one column");

        Map<String, Object> duplicateColumns = new LinkedHashMap<>();
        duplicateColumns.put("user_id", "one");
        duplicateColumns.put("USER_ID", "two");
        assertThatThrownBy(() -> RowKey.of("users", duplicateColumns))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate fixture key column");
        assertThatThrownBy(() -> RowKey.of("users", "user id", "one")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RowKey.of("users", "user_id", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> RowKey.of("users", "user_id", " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be blank");
    }

    @Test
    void snapshotsAndProtectsKeyAndOperationInputs() {
        Map<String, Object> criteria = new LinkedHashMap<>();
        criteria.put("user_id", "before");
        RowKey key = RowKey.of("users", criteria);
        criteria.put("user_id", "after");
        assertThat(key.criteria().get("user_id")).isEqualTo("before");
        assertThatThrownBy(() -> key.criteria().clear()).isInstanceOf(UnsupportedOperationException.class);

        Map<String, Object> columns = new LinkedHashMap<>();
        columns.put("user_name", "before");
        var insert = new FixturePlan.Insert(key, columns);
        columns.put("user_name", "after");
        assertThat(insert.columns().get("user_name")).isEqualTo("before");
        assertThatThrownBy(() -> insert.columns().clear()).isInstanceOf(UnsupportedOperationException.class);

        List<FixturePlan.Operation> operations = new ArrayList<>();
        operations.add(insert);
        FixturePlan<String> plan = new FixturePlan<>("data", operations);
        operations.clear();
        assertThat(plan.operations()).containsExactly(insert);
        assertThatThrownBy(() -> plan.operations().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
