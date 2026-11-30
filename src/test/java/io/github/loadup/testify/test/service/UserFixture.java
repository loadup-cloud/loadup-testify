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

import io.github.loadup.testify.fixture.FixturePlan;
import io.github.loadup.testify.fixture.RowKey;
import io.github.loadup.testify.fixture.TestifyFixture;
import io.github.loadup.testify.test.model.User;
import java.util.Map;
import java.util.UUID;

final class UserFixture {

    static final TestifyFixture<String, User> NEW_USER = name -> {
        User user = newUser(name);
        return FixturePlan.of(user, reserve(row(user)));
    };

    static final TestifyFixture<String, User> EXISTING_USER = name -> {
        User user = newUser(name);
        return FixturePlan.of(
                user,
                insert(
                        row(user),
                        Map.of(
                                "user_name",
                                name,
                                "email",
                                user.getEmail(),
                                "status",
                                "ACTIVE",
                                "created_at",
                                user.getCreatedAt())));
    };

    private UserFixture() {}

    static RowKey row(User user) {
        return RowKey.of("users", "user_id", user.getUserId());
    }

    private static User newUser(String name) {
        String id = UUID.randomUUID().toString();
        return new User(id, name, id + "@example.test");
    }
}
