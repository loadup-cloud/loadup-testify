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

package io.github.loadup.testify.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import io.github.loadup.testify.fixture.FixtureSession;
import io.github.loadup.testify.starter.TestifyTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class SessionConfigurationIT {

    @Test
    void rejectsMismatchedTransactionManagerOnlyWhenAMethodRequestsFixtures() {
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(ConsumerCases.class))
                // The case class stays disabled for IDE discovery and runs only through this launcher.
                .configurationParameter("junit.jupiter.conditions.deactivate", "org.junit.*DisabledCondition")
                .build();
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, listener);

        var result = listener.getSummary();
        assertThat(result.getTestsSucceededCount()).isEqualTo(1);
        assertThat(result.getFailures())
                .singleElement()
                .satisfies(failure -> assertThat(failure.getException())
                        .isInstanceOf(ParameterResolutionException.class)
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("transaction manager for the selected data source"));
    }

    @Disabled("Executed by the enclosing configuration test")
    @TestifyTest(classes = MismatchedConfiguration.class, webEnvironment = WebEnvironment.NONE)
    static class ConsumerCases {
        @Test
        void ordinaryMethodRunsWithoutOpeningAFixtureSession() {}

        @Test
        void requestingFixturesFailsBeforeTheBody(FixtureSession db) {
            throw new AssertionError("The mismatched transaction manager was accepted");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MismatchedConfiguration {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource();
        }

        @Bean
        JdbcClient jdbcClient(DataSource dataSource) {
            return JdbcClient.create(dataSource);
        }

        @Bean
        DataSourceTransactionManager transactionManager() {
            return new DataSourceTransactionManager(new DriverManagerDataSource());
        }
    }
}
