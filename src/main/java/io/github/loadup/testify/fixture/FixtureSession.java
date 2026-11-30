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

/** Database operations scoped to one JUnit test invocation. */
public interface FixtureSession extends FixtureExpectations {

    /** Build, validate and commit the fixture plan before returning its data to the test. */
    <I, T> T given(TestifyFixture<I, T> fixture, I input);

    /** Check a row immediately on the current JDBC connection without claiming it for cleanup. */
    FixtureExpectations assertNow();

    /** Set the maximum polling time for each expectation registered through this view. */
    FixtureExpectations eventually(Duration timeout);

    @Override
    default void expect(RowKey row, String column, Object expected) {
        eventually(Duration.ZERO).expect(row, column, expected);
    }

    @Override
    default void expectTime(RowKey row, String column, Temporal expected, Duration tolerance) {
        eventually(Duration.ZERO).expectTime(row, column, expected, tolerance);
    }

    @Override
    default void expectJson(RowKey row, String column, Object expected) {
        eventually(Duration.ZERO).expectJson(row, column, expected);
    }
}
