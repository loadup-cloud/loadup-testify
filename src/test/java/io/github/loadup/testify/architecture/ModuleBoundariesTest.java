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
package io.github.loadup.testify.architecture;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import io.github.loadup.testify.architecture.fixture.app.DirectService;
import io.github.loadup.testify.architecture.fixture.app.ForeignWiring;
import io.github.loadup.testify.architecture.fixture.app.UseCase;
import io.github.loadup.testify.architecture.fixture.app.Wiring;
import io.github.loadup.testify.architecture.fixture.app.service.LayeredService;
import io.github.loadup.testify.architecture.fixture.app.service.LeakingService;
import io.github.loadup.testify.architecture.fixture.domain.Example;
import io.github.loadup.testify.architecture.fixture.domain.Port;
import io.github.loadup.testify.architecture.fixture.infrastructure.Store;
import io.github.loadup.testify.architecture.fixture.web.ForeignCaller;
import io.github.loadup.testify.architecture.other.app.InternalService;
import io.github.loadup.testify.architecture.other.client.Contract;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModuleBoundariesTest {
    private static final String ROOT = ModuleBoundariesTest.class.getPackageName() + ".fixture";
    private final ClassFileImporter importer = new ClassFileImporter();

    @Test
    void simpleModuleMayUseForeignContract() {
        ModuleBoundaries.check(ROOT, importer.importClasses(UseCase.class, Contract.class));
    }

    @Test
    void rejectsDirectServiceUsingStore() {
        rejects(DirectService.class, Store.class);
    }

    @Test
    void layeredServiceMayUseDomainPort() {
        ModuleBoundaries.check(ROOT, importer.importClasses(LayeredService.class, Port.class));
    }

    @Test
    void rejectsLayeredServiceUsingStore() {
        rejects(LeakingService.class, Store.class);
    }

    @Test
    void rejectsDomainUsingStore() {
        rejects(Example.class, Store.class);
    }

    @Test
    void rejectsForeignImplementation() {
        rejects(ForeignCaller.class, InternalService.class);
    }

    @Test
    void permitsLocalAutoConfiguration() {
        ModuleBoundaries.check(ROOT, importer.importClasses(Wiring.class, Store.class));
    }

    @Test
    void autoConfigurationCannotUseForeignImplementation() {
        rejects(ForeignWiring.class, InternalService.class);
    }

    @Test
    void rejectsWiringAcrossArtifacts(@TempDir Path dir) throws IOException {
        Path app = dir.resolve("app");
        Path persistence = dir.resolve("persistence");
        copyClass(Wiring.class, app);
        copyClass(Store.class, persistence);
        rejects(Wiring.class, Store.class, importer.importPaths(app, persistence));
    }

    private static void copyClass(Class<?> type, Path output) throws IOException {
        String resource = type.getName().replace('.', '/') + ".class";
        Path file = output.resolve(resource);
        Files.createDirectories(file.getParent());
        try (var input = type.getResourceAsStream("/" + resource)) {
            Files.copy(input, file);
        }
    }

    private void rejects(Class<?> origin, Class<?> target) {
        rejects(origin, target, importer.importClasses(origin, target));
    }

    private static void rejects(Class<?> origin, Class<?> target, JavaClasses classes) {
        var error = assertThrows(AssertionError.class, () -> ModuleBoundaries.check(ROOT, classes));
        assertTrue(error.getMessage().contains(origin.getName()), error::getMessage);
        assertTrue(error.getMessage().contains(target.getName()), error::getMessage);
    }
}
