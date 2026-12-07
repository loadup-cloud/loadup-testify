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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.starter.TestifyTest;
import io.github.loadup.testify.test.TestApplication;
import io.github.loadup.testify.test.model.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@TestifyTest(
        classes = {TestApplication.class, FixtureWebConfiguration.class},
        properties = "spring.sql.init.mode=never")
class MockMvcFixtureIT {

    @Autowired
    private WebApplicationContext context;

    @Test
    void defaultMockEnvironmentDispatchesAgainstPreparedRows(FixtureSession db) throws Exception {
        User user = db.given(EXISTING_USER, "Lin");
        MockMvcBuilders.webAppContextSetup(context)
                .build()
                .perform(post("/users/{id}/suspend", user.getUserId()))
                .andExpect(status().isOk())
                .andExpect(content().string("Lin"));
        db.expect(UserFixture.row(user), "status", "SUSPENDED");
    }
}
