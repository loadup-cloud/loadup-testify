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

import java.time.Duration;
import java.time.temporal.Temporal;

/** Column checks performed after the test body succeeds. */
public interface FixtureExpectations {

    /** Compare values, comparing two numbers by value regardless of JDBC type or scale. */
    void expect(RowKey row, String column, Object expected);

    /** Compare timestamps or times using an inclusive, non-negative tolerance. */
    void expectTime(RowKey row, String column, Temporal expected, Duration tolerance);

    /** Compare JSON structurally. Expected may be JSON text or a value such as a Map, List or JsonNode. */
    void expectJson(RowKey row, String column, Object expected);
}
