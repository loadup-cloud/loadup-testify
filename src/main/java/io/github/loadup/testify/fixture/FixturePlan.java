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

package io.github.loadup.testify.fixture;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Business data and ordered row operations to prepare in one transaction. */
public record FixturePlan<T>(T data, List<Operation> operations) {

    public FixturePlan {
        operations = List.copyOf(operations);
    }

    public static <T> FixturePlan<T> of(T data, Operation... operations) {
        return new FixturePlan<>(data, List.of(operations));
    }

    /** Insert a row after pre-cleaning it. Key columns belong to the key. */
    public static Operation insert(RowKey key, Map<String, ?> columns) {
        return new Insert(key, columns);
    }

    /** Claim a row for the application to create after fixture preparation commits. */
    public static Operation reserve(RowKey key) {
        return new Reserve(key);
    }

    public sealed interface Operation permits Insert, Reserve {
        RowKey key();
    }

    public record Insert(RowKey key, Map<String, ?> columns) implements Operation {
        public Insert {
            Objects.requireNonNull(key, "Fixture row key");
            columns = Collections.unmodifiableMap(new LinkedHashMap<>(columns));
        }
    }

    public record Reserve(RowKey key) implements Operation {
        public Reserve {
            Objects.requireNonNull(key, "Fixture row key");
        }
    }
}
