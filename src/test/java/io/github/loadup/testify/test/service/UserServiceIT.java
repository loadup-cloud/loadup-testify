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

import static io.github.loadup.testify.test.service.UserFixture.EXISTING_USER;
import static io.github.loadup.testify.test.service.UserFixture.NEW_USER;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.starter.fixture.TestifyTest;
import io.github.loadup.testify.test.TestApplication;
import io.github.loadup.testify.test.model.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@TestifyTest(classes = TestApplication.class)
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class UserServiceIT {

    @Autowired
    private UserService userService;

    @Test
    void createsAnActiveUser(FixtureSession db) {
        User input = db.given(NEW_USER, "Grace");

        User saved = userService.createUser(input);

        assertThat(saved.getUserId()).isEqualTo(input.getUserId());
        db.expect(UserFixture.row(input), "status", "ACTIVE");
    }

    @Test
    void readsAnExistingUser(FixtureSession db) {
        User existing = db.given(EXISTING_USER, "Grace");

        User found = userService.getUserById(existing.getUserId());

        assertThat(found.getUserName()).isEqualTo("Grace");
    }
}
