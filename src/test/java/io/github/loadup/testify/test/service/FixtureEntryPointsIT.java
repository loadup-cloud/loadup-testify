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
import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.starter.TestifyTest;
import io.github.loadup.testify.test.TestApplication;
import io.github.loadup.testify.test.model.User;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

@TestifyTest(
        classes = {TestApplication.class, FixtureWebConfiguration.class},
        properties = "spring.sql.init.mode=never",
        webEnvironment = WebEnvironment.RANDOM_PORT)
class FixtureEntryPointsIT {

    @Autowired
    private FixtureWebConfiguration.UserFacade facade;

    @Value("${local.server.port}")
    private int port;

    @Test
    void facadeCanReadCommittedFixtureAndChangeItsState(FixtureSession db) {
        User user = db.given(EXISTING_USER, "Ada");

        assertThat(facade.suspend(user.getUserId())).isEqualTo("Ada");
        db.expect(UserFixture.row(user), "status", "SUSPENDED");
    }

    @Test
    void httpHandlerSeesCommittedFixtureAndWritesBackToTheSameDatabase(FixtureSession db) throws Exception {
        User user = db.given(EXISTING_USER, "Grace");
        URI endpoint = URI.create("http://127.0.0.1:" + port + "/users/" + user.getUserId() + "/suspend");
        var request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("Grace");
        }
        db.expect(UserFixture.row(user), "status", "SUSPENDED");
    }
}
