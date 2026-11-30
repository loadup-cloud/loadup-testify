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
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** A single row identified by a key unique to the current test invocation. */
public record RowKey(String table, Map<String, ?> criteria) {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    public RowKey {
        requireIdentifier(table);
        if (Objects.requireNonNull(criteria, "Fixture key criteria").isEmpty()) {
            throw new IllegalArgumentException("Fixture key must include at least one column");
        }
        var sorted = new TreeMap<String, Object>();
        var columnNames = new HashSet<String>();
        criteria.forEach((column, value) -> {
            requireIdentifier(column);
            if (!columnNames.add(column.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate fixture key column: " + column);
            }
            Objects.requireNonNull(value, "Fixture key value for " + column);
            if (value instanceof String text && text.isBlank()) {
                throw new IllegalArgumentException("Fixture key value must not be blank: " + column);
            }
            sorted.put(column, value);
        });
        criteria = Collections.unmodifiableMap(sorted);
    }

    public static RowKey of(String table, String column, Object value) {
        return new RowKey(table, Collections.singletonMap(column, value));
    }

    public static RowKey of(String table, Map<String, ?> criteria) {
        return new RowKey(table, criteria);
    }

    public static String requireIdentifier(String identifier) {
        if (identifier == null || !IDENTIFIER.matcher(identifier).matches()) {
            throw new IllegalArgumentException("Invalid fixture SQL identifier: " + identifier);
        }
        return identifier;
    }

    @Override
    public String toString() {
        return criteria.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(", ", table + "[", "]"));
    }
}
