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

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.Temporal;
import java.util.Objects;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class ColumnComparisons {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private ColumnComparisons() {}

    static Function<Object, MatchResult> equalTo(Object expected) {
        return actual -> valuesEqual(actual, expected) ? MatchResult.pass() : MatchResult.fail(actual, expected, null);
    }

    static Function<Object, MatchResult> within(Temporal expected, Duration tolerance) {
        Objects.requireNonNull(tolerance, "Time tolerance");
        if (tolerance.isNegative()) {
            throw new IllegalArgumentException("Time tolerance must not be negative: " + tolerance);
        }
        Temporal reference = toTime(Objects.requireNonNull(expected, "Expected time"), false);
        return actual -> {
            try {
                Temporal observed = toTime(actual, reference instanceof Instant);
                if (reference.getClass() != observed.getClass()) {
                    throw new IllegalArgumentException(
                            "Expected a " + reference.getClass().getSimpleName() + " value");
                }
                Duration difference = Duration.between(reference, observed).abs();
                return difference.compareTo(tolerance) <= 0
                        ? MatchResult.pass()
                        : MatchResult.fail(
                                actual, expected, "difference " + difference + " exceeds tolerance " + tolerance);
            } catch (DateTimeException | IllegalArgumentException e) {
                return MatchResult.fail(actual, expected, e.getMessage());
            }
        };
    }

    static Function<Object, MatchResult> sameJson(Object expected) {
        JsonNode reference = jsonTree(Objects.requireNonNull(expected, "Expected JSON. Use expect for SQL NULL."));
        return actual -> {
            if (actual == null) {
                return MatchResult.fail(null, reference, "column contains SQL NULL");
            }
            try {
                JsonNode observed = jsonTree(actual);
                return reference.equals(ColumnComparisons::compareJsonLeaves, observed)
                        ? MatchResult.pass()
                        : MatchResult.fail(observed, reference, "JSON structure differs");
            } catch (IllegalArgumentException e) {
                return MatchResult.fail(actual, reference, e.getMessage());
            }
        };
    }

    private static boolean valuesEqual(Object actual, Object expected) {
        if (actual instanceof Number left && expected instanceof Number right) {
            try {
                return new BigDecimal(left.toString()).compareTo(new BigDecimal(right.toString())) == 0;
            } catch (NumberFormatException ignored) {
                // Fall back to normal equality for non-finite floating-point values.
            }
        }
        return Objects.deepEquals(actual, expected);
    }

    private static Temporal toTime(Object value, boolean timestampAsInstant) {
        return switch (value) {
            case Timestamp timestamp -> timestampAsInstant ? timestamp.toInstant() : timestamp.toLocalDateTime();
            case Date date -> date.toLocalDate().atStartOfDay();
            case Time time -> time.toLocalTime();
            case LocalDate date -> date.atStartOfDay();
            case LocalDateTime dateTime -> dateTime;
            case LocalTime time -> time;
            case Instant instant -> instant;
            case OffsetDateTime dateTime -> dateTime.toInstant();
            case ZonedDateTime dateTime -> dateTime.toInstant();
            case null, default -> throw new IllegalArgumentException("Unsupported time value: " + value);
        };
    }

    private static JsonNode jsonTree(Object value) {
        try {
            JsonNode node = value instanceof String text ? JSON.readTree(text) : JSON.valueToTree(value);
            if (node == null || node.isMissingNode()) {
                throw new IllegalArgumentException("Expected a JSON value");
            }
            return node;
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Invalid JSON: " + e.getOriginalMessage(), e);
        }
    }

    private static int compareJsonLeaves(JsonNode left, JsonNode right) {
        if (left.isNumber() && right.isNumber()) {
            return left.decimalValue().compareTo(right.decimalValue());
        }
        return left.equals(right) ? 0 : 1;
    }
}
