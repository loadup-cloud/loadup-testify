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

import io.github.loadup.testify.test.model.User;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

@TestConfiguration(proxyBeanMethods = false)
class FixtureWebConfiguration {
    interface UserFacade {
        String suspend(String id);
    }

    @Bean
    DataSource dataSource() {
        return new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema-users.sql")
                .build();
    }

    @Bean
    UserFacade userFacade(UserService users) {
        return id -> {
            User user = users.getUserById(id);
            users.updateUserStatus(id, "SUSPENDED");
            return user.getUserName();
        };
    }

    @Bean
    RouterFunction<ServerResponse> userRoutes(UserFacade facade) {
        return RouterFunctions.route()
                .POST(
                        "/users/{id}/suspend",
                        request -> ServerResponse.ok().body(facade.suspend(request.pathVariable("id"))))
                .build();
    }
}
