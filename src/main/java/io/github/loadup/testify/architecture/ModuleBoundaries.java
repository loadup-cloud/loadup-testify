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
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.Optional;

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
        classes()
                .that()
                .resideInAPackage(root + ".app..")
                .should(accessInfrastructureOnlyFromWiring(root))
                .allowEmptyShould(true)
                .check(classes);
        forbid(
                classes,
                root + ".client..",
                root + ".app..",
                root + ".infrastructure..",
                root + ".domain..",
                root + ".adapter..",
                root + ".web..");
        var internal = resideInAnyPackage(
                "io.github.loadup..infrastructure..",
                "io.github.loadup..app..",
                "io.github.loadup..adapter..",
                "io.github.loadup..web..",
                "io.github.loadup..domain..");
        noClasses()
                .that()
                .resideInAPackage(root + "..")
                .should()
                .dependOnClassesThat(internal.and(resideOutsideOfPackage(root + ".."))
                        .and(resideOutsideOfPackage("io.github.loadup.commons.domain..")))
                .check(classes);
    }

    private static ArchCondition<JavaClass> accessInfrastructureOnlyFromWiring(String root) {
        var infrastructure = resideInAPackage("..infrastructure..");
        var local = resideInAPackage(root + ".infrastructure..");
        return new ArchCondition<>("access infrastructure only from same-artifact auto-configuration") {
            @Override
            public void check(JavaClass origin, ConditionEvents events) {
                boolean wiring = origin.isAnnotatedWith("org.springframework.boot.autoconfigure.AutoConfiguration");
                for (var dependency : origin.getDirectDependenciesFromSelf()) {
                    JavaClass target = dependency.getTargetClass();
                    if (!infrastructure.test(target)) {
                        continue;
                    }
                    if (wiring && local.test(target) && sameArtifact(origin, target)) {
                        continue;
                    }
                    events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                }
            }
        };
    }

    private static boolean sameArtifact(JavaClass origin, JavaClass target) {
        var source = artifact(origin);
        return source.isPresent() && source.equals(artifact(target));
    }

    private static Optional<String> artifact(JavaClass type) {
        String path = type.getName().replace('.', '/') + ".class";
        return type.getSource()
                .map(source -> source.getUri().toString())
                .filter(uri -> uri.endsWith(path))
                .map(uri -> uri.substring(0, uri.length() - path.length()));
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
