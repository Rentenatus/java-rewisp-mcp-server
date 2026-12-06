/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.model.ProjectEntry;

import spoon.reflect.declaration.CtType;

/**
 * N50: multi-source-root projects (several source folders per {@code .iml}, or sibling
 * {@code src*} directories) must load ALL roots into the Spoon model — previously only
 * {@code src} was used, so e.g. {@code src_jme} types were missing.
 *
 * @author Janusch Rentenatus
 */
class MultiSourceRootTest {

    @TempDir
    Path tempDir;

    private Set<String> loadTypeNames(Path root) throws Exception {
        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(root.toString(), null, null, true, true);
        try {
            return entry.model().getAllTypes().stream()
                    .map(CtType::getQualifiedName).collect(Collectors.toSet());
        } finally {
            mgr.remove(entry.name());
        }
    }

    @Test
    void imlSourceFoldersAreAllLoaded() throws Exception {
        Path root = tempDir.resolve("proj");
        Files.createDirectories(root.resolve("src/app"));
        Files.createDirectories(root.resolve("src_jme/jme"));
        Files.writeString(root.resolve("src/app/A.java"), "package app; public class A {}\n");
        Files.writeString(root.resolve("src_jme/jme/B.java"), "package jme; public class B {}\n");
        Files.writeString(root.resolve("proj.iml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <module type="JAVA_MODULE">
                  <component name="NewModuleRootManager">
                    <content url="file://$MODULE_DIR$">
                      <sourceFolder url="file://$MODULE_DIR$/src" isTestSource="false" />
                      <sourceFolder url="file://$MODULE_DIR$/src_jme" isTestSource="false" />
                    </content>
                  </component>
                </module>
                """);

        Set<String> names = loadTypeNames(root);

        assertTrue(names.contains("app.A"), "src must be loaded: " + names);
        assertTrue(names.contains("jme.B"), "src_jme (from .iml) must be a source root too, got: " + names);
    }

    @Test
    void srcStarSiblingsAreAllLoadedWithoutIml() throws Exception {
        Path root = tempDir.resolve("proj2");
        Files.createDirectories(root.resolve("src/app"));
        Files.createDirectories(root.resolve("src_extra/extra"));
        Files.writeString(root.resolve("src/app/A.java"), "package app; public class A {}\n");
        Files.writeString(root.resolve("src_extra/extra/E.java"), "package extra; public class E {}\n");

        Set<String> names = loadTypeNames(root);

        assertTrue(names.contains("app.A"), "src must be loaded: " + names);
        assertTrue(names.contains("extra.E"), "src_extra must be a source root too, got: " + names);
    }

    @Test
    void plainSrcOnlyStillWorks() throws Exception {
        Path root = tempDir.resolve("proj3");
        Files.createDirectories(root.resolve("src/app"));
        Files.writeString(root.resolve("src/app/A.java"), "package app; public class A {}\n");

        Set<String> names = loadTypeNames(root);

        assertTrue(names.contains("app.A"), "src must be loaded: " + names);
    }
}
