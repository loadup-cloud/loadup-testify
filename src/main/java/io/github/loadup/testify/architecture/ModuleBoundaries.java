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

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/** Production package boundaries for a single LoadUp business module. */
public final class ModuleBoundaries {
    private ModuleBoundaries() {}

    public static void check(String root) {
        var classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(root);
        if (classes.isEmpty()) {
            throw new IllegalArgumentException("No production classes under " + root);
        }
        check(root, classes);
    }

    static void check(String root, JavaClasses classes) {
        forbid(classes, root + ".domain..", "..infrastructure..", "..adapter..", "..app..", "..client.http..");
        forbid(classes, root + ".app..", "..client.http..");
        forbid(classes, root + ".app.service..", "..infrastructure..");
        forbid(classes, root + ".client..", root + ".app..", root + ".infrastructure..", root + ".domain..");
        noClasses()
                .that()
                .resideInAPackage(root + "..")
                .should()
                .dependOnClassesThat(
                        resideInAPackage("io.github.loadup..infrastructure..").and(resideOutsideOfPackage(root + "..")))
                .check(classes);
    }

    private static void forbid(JavaClasses classes, String source, String... targets) {
        noClasses()
                .that()
                .resideInAPackage(source)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(targets)
                .allowEmptyShould(true)
                .check(classes);
    }
}
