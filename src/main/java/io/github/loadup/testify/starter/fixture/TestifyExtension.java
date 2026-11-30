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

import io.github.loadup.testify.fixture.FixtureSession;
import javax.sql.DataSource;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.junit.jupiter.SpringExtension;

final class TestifyExtension implements ParameterResolver, AfterTestExecutionCallback, AfterEachCallback {

    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(TestifyExtension.class);
    private static final String SESSION_KEY = "fixtureSession";

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        return parameter.getParameter().getType() == FixtureSession.class
                && context.getTestMethod()
                        .filter(method -> method.equals(parameter.getDeclaringExecutable()))
                        .isPresent();
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        return context.getStore(NAMESPACE)
                .computeIfAbsent(SESSION_KEY, key -> openSession(context), JdbcFixtureSession.class);
    }

    @Override
    public void afterTestExecution(ExtensionContext context) {
        JdbcFixtureSession session = context.getStore(NAMESPACE).get(SESSION_KEY, JdbcFixtureSession.class);
        if (session != null && context.getExecutionException().isEmpty()) {
            session.verifyExpectations();
        }
    }

    @Override
    public void afterEach(ExtensionContext context) {
        JdbcFixtureSession session = context.getStore(NAMESPACE).remove(SESSION_KEY, JdbcFixtureSession.class);
        if (session != null) {
            // Jupiter keeps the first failure and suppresses subsequent callback failures.
            session.clean();
        }
    }

    private JdbcFixtureSession openSession(ExtensionContext context) {
        ApplicationContext application = SpringExtension.getApplicationContext(context);
        DataSource dataSource = application.getBean(DataSource.class);
        DataSourceTransactionManager manager = application.getBean(DataSourceTransactionManager.class);
        if (manager.getDataSource() != dataSource) {
            throw new IllegalStateException("Testify requires a JDBC transaction manager for the selected data source");
        }
        return new JdbcFixtureSession(application.getBean(JdbcClient.class), manager);
    }
}
