/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package de.jare.rewisp.edit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.model.ProjectEntry;

import spoon.reflect.declaration.CtType;

/**
 * Tests for {@link AutoImportResolver}.
 *
 * @author Janusch Rentenatus
 */
class AutoImportResolverTest {

    @TempDir
    Path tempDir;

    @Test
    void resolvesProjectTypeAndAddsImport() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src.resolve("com/pkg/model"));
        Files.createDirectories(src.resolve("com/pkg/app"));
        Files.writeString(src.resolve("com/pkg/model/Service.java"), """
            package com.pkg.model;
            class Service {
                String getName() { return "Service"; }
            }
            """);
        Files.writeString(src.resolve("com/pkg/app/Client.java"), """
            package com.pkg.app;
            class Client {
                String fetch() { return "Client"; }
            }
            """);

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);

        CtType<?> clientType = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("Client"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, clientType, "return new Service().getName();");

        assertTrue(result.importsToAdd().contains("com.pkg.model.Service"),
                "cross-package project type must yield an import, got: " + result.importsToAdd());
        assertTrue(result.unresolvedTypes().isEmpty());
        mgr.remove(entry.name());
    }

    @Test
    void javaLangTypesNotAdded() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X { String s; }");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, type, "String s = Integer.toString(42);");

        assertFalse(result.importsToAdd().contains("String"));
        assertFalse(result.importsToAdd().contains("Integer"));
        mgr.remove(entry.name());
    }

    @Test
    void unresolvedTypeReported() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, type, "LocalDateTime now = LocalDateTime.now();");

        assertTrue(result.unresolvedTypes().contains("LocalDateTime"));
        mgr.remove(entry.name());
    }

    @Test
    void capitalizedWordsInStringsAndCommentsAreIgnored() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        // "Failed" is inside a string literal; "TODO" and "Review" are in comments.
        // None of these are real types, so they must not be reported as unresolved.
        var result = resolver.resolve(entry, type,
                "throw new RuntimeException(\"Failed\"); // TODO: Review this");

        assertTrue(result.unresolvedTypes().isEmpty(),
                "string/comment words should not be resolved as types, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void samePackageTypeNotAdded() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("A.java"), "class A { }");
        Files.writeString(src.resolve("B.java"), "class B { A getA() { return new A(); } }");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);

        CtType<?> bType = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("B"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, bType, "return new A();");

        // A is in the same (default) package — no import needed
        assertFalse(result.importsToAdd().contains("A"));
        mgr.remove(entry.name());
    }

    // --- Bug fix tests: static constant access, JDK types, java.lang exceptions ---

    @Test
    void staticConstantAccessNotMistakenForType() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        // Color.WHITE — WHITE is a static constant, not a type.
        // BorderLayout.CENTER — CENTER is a static constant, not a type.
        var result = resolver.resolve(entry, type,
                "java.awt.Color c = java.awt.Color.WHITE;");
        // WHITE must not appear in unresolved; Color is a JDK FQN so it's fine too
        assertTrue(result.unresolvedTypes().isEmpty(),
                "static constants should not be unresolved, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void javaLangExceptionNotInHardcodedListResolved() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        // InterruptedException is in java.lang but not in the hardcoded list.
        // It should be resolved via Class.forName("java.lang.InterruptedException").
        var result = resolver.resolve(entry, type,
                "try { Thread.sleep(100); } catch (InterruptedException ex) { }");
        assertTrue(result.unresolvedTypes().isEmpty(),
                "InterruptedException should be resolved as java.lang, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void jdkTypeViaFullyQualifiedNameResolved() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        // javax.swing.Timer is a JDK type referenced via FQN in the body.
        // Timer should be resolved via Class.forName("javax.swing.Timer").
        var result = resolver.resolve(entry, type,
                "javax.swing.Timer t = new javax.swing.Timer(200, null);");
        assertTrue(result.unresolvedTypes().isEmpty(),
                "javax.swing.Timer should be resolved as JDK type, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void nonExistentTypeStillReportedAsUnresolved() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        // NonExistentType is not a project type, not in java.lang, and no FQN
        // in the body that Class.forName can resolve — must stay unresolved.
        var result = resolver.resolve(entry, type,
                "NonExistentType x = new NonExistentType();");
        assertTrue(result.unresolvedTypes().contains("NonExistentType"),
                "non-existent type should be unresolved, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void manualImportDisambiguatesSameSimpleName() throws Exception {
        // "List" is ambiguous between java.util.List and java.awt.List. With a
        // manual import of java.util.List, the resolver should accept it and
        // add the import, without leaving the type unresolved.
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, type,
                "List<String> items;",
                java.util.List.of("java.util.List"));

        assertTrue(result.importsToAdd().contains("java.util.List"),
                "manual FQN should be added to imports, got: " + result.importsToAdd());
        assertTrue(result.unresolvedTypes().isEmpty(),
                "no unresolved types expected, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void manualImportInvalidFqnReportedAsUnresolved() throws Exception {
        // A manual import that is neither a project type nor a loadable JDK
        // class must be reported as unresolved, so the agent cannot inject a
        // non-existent import that would break compilation.
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, type,
                "List<String> items;",
                java.util.List.of("com.does.not.exist.List"));

        assertTrue(result.unresolvedTypes().stream().anyMatch(u -> u.contains("List")),
                "invalid manual FQN should be reported unresolved, got: " + result.unresolvedTypes());
        assertTrue(result.importsToAdd().isEmpty(),
                "no imports should be added for an invalid FQN, got: " + result.importsToAdd());
        mgr.remove(entry.name());
    }

    @Test
    void manualImportProjectTypeResolves() throws Exception {
        // A manual import pointing at a project type should resolve even if
        // the same simple name exists in the JDK (manual override wins).
        // Service lives in another package so the same-package shortcut does
        // not apply — the manual FQN must end up in the import list.
        Path src = tempDir.resolve("src");
        Files.createDirectories(src.resolve("com/pkg/app"));
        Files.createDirectories(src.resolve("com/pkg/model"));
        Files.writeString(src.resolve("com/pkg/app/X.java"),
                "package com.pkg.app;\nclass X {}\n");
        Files.writeString(src.resolve("com/pkg/model/Service.java"),
                "package com.pkg.model;\nclass Service {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("X")).findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        // Reference "Service" with a manual FQN that matches the project type.
        var result = resolver.resolve(entry, type,
                "Service s = new Service();",
                java.util.List.of("com.pkg.model.Service"));

        assertTrue(result.importsToAdd().contains("com.pkg.model.Service"),
                "manual project FQN should be added, got: " + result.importsToAdd());
        assertTrue(result.unresolvedTypes().isEmpty(),
                "no unresolved types expected, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void fqnUsageInClassDoesNotSuppressImport() throws Exception {
        // Bug aus dem Battleship-Dogfooding: Die Klasse nutzt javax.swing.JLabel
        // als FQN in einem Feld; der neue Body nutzt den Simple Name. Der Import
        // muss trotzdem eingefügt werden — getReferencedTypes() hatte ihn
        // fälschlich als "bereits importiert" übersprungen (javac: 3 Fehler).
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("F.java"),
                "class F { javax.swing.JLabel label = new javax.swing.JLabel(); }");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);

        CtType<?> fType = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("F"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, fType, "JLabel l2 = new JLabel();",
                java.util.List.of("javax.swing.JLabel"));

        assertTrue(result.importsToAdd().contains("javax.swing.JLabel"),
                "Import für Simple-Name-Nutzung muss eingefügt werden, got: " + result.importsToAdd());
        mgr.remove(entry.name());
    }

    @Test
    void onDemandImportCoversSimpleName() throws Exception {
        // Ein vorhandener 'import java.awt.*;' deckt java.awt.Color ab — kein
        // redundanter Einzelimport darf zusätzlich eingefügt werden.
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("G.java"),
                "import java.awt.*;\nclass G { }");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);

        CtType<?> gType = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("G"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, gType, "Color c = new Color(1, 2, 3);");

        assertFalse(result.importsToAdd().contains("java.awt.Color"),
                "On-Demand-Import deckt den Simple Name ab, got: " + result.importsToAdd());
        assertTrue(result.unresolvedTypes().isEmpty(),
                "Color ist über den Wildcard-Import auflösbar, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    // --- N44 (2026-11-28 live session): nested types ---

    @Test
    void nestedTypeOfTargetClassIsInScope() throws Exception {
        // A nested type of the target class is in scope without an import
        // (Java semantics) and must NOT be reported as UNRESOLVED_TYPES.
        Path src = tempDir.resolve("src");
        Files.createDirectories(src.resolve("app"));
        Files.writeString(src.resolve("app/Runner.java"), """
            package app;
            public class Runner {
                public record CandidateResult(String name) {}
                public record Selection(CandidateResult winner) {}
            }
            """);

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> runner = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("Runner"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, runner,
                "CandidateResult r = new CandidateResult(\"x\"); Selection s = new Selection(r);");

        assertTrue(result.unresolvedTypes().isEmpty(),
                "nested types of the target class are in scope, got unresolved: " + result.unresolvedTypes());
        assertFalse(result.importsToAdd().stream().anyMatch(i -> i.contains("CandidateResult")),
                "no import needed for in-scope nested types, got: " + result.importsToAdd());
        mgr.remove(entry.name());
    }

    @Test
    void manualImportNestedTypeFqnAccepted() throws Exception {
        // imports=["app.Runner.CandidateResult"] must be accepted as a valid
        // project type (TypeLookup.find understands a.Outer.Inner), not rejected
        // with "not a project type or loadable JDK class".
        Path src = tempDir.resolve("src");
        Files.createDirectories(src.resolve("app"));
        Files.writeString(src.resolve("app/Runner.java"), """
            package app;
            public class Runner {
                public record CandidateResult(String name) {}
            }
            """);

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> runner = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("Runner"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, runner,
                "CandidateResult r = new CandidateResult(\"x\");",
                java.util.List.of("app.Runner.CandidateResult"));

        assertTrue(result.unresolvedTypes().isEmpty(),
                "nested-type FQN via imports param must resolve, got unresolved: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    @Test
    void nestedTypeOfOtherClassYieldsImport() throws Exception {
        // A nested type of ANOTHER class needs an import of its FQN
        // (model.Holder.Inner) — the resolver must find nested types by simple
        // name, not only top-level types.
        Path src = tempDir.resolve("src");
        Files.createDirectories(src.resolve("app"));
        Files.createDirectories(src.resolve("model"));
        Files.writeString(src.resolve("app/Runner.java"), """
            package app;
            public class Runner {}
            """);
        Files.writeString(src.resolve("model/Holder.java"), """
            package model;
            public class Holder {
                public static class Inner {}
            }
            """);

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> runner = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("Runner"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, runner, "Inner i = new Inner();");

        assertTrue(result.unresolvedTypes().isEmpty(),
                "nested type of another class must resolve, got unresolved: " + result.unresolvedTypes());
        assertTrue(result.importsToAdd().contains("model.Holder.Inner"),
                "import of the nested FQN expected, got: " + result.importsToAdd());
        mgr.remove(entry.name());
    }

    /** N11: add_class body — self-reference (constructor/static factory) and own constant are no types. */
    @Test
    void n11_selfReferenceAndOwnConstantInNewClassBodyNotUnresolved() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);

        AutoImportResolver resolver = new AutoImportResolver();
        // add_class scenario: targetClass == null, class name passed as selfSimpleName
        var result = resolver.resolve(entry, null,
                "private static final int SIZE = 8;\n"
                        + "public int[] cells = new int[SIZE];\n"
                        + "public static Grid create() { return new Grid(); }",
                List.of(), "Grid");

        assertTrue(result.unresolvedTypes().isEmpty(),
                "self-reference/own constant must not be unresolved, got: " + result.unresolvedTypes());
        assertTrue(result.importsToAdd().isEmpty(), "no imports expected, got: " + result.importsToAdd());
        mgr.remove(entry.name());
    }

    /** N11: field constant of the target class used in a method body is a field access, not a type. */
    @Test
    void n11_fieldConstantOfTargetClassInBodyNotUnresolved() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("Board.java"), """
            class Board {
                static final int SIZE = 8;
                int[] cells = new int[SIZE];
            }
            """);

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> board = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("Board"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, board, "int[] copy = new int[SIZE];");

        assertTrue(result.unresolvedTypes().isEmpty(),
                "field constant must not be unresolved, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    /** N11: local constant declared in the same body text is not a type. */
    @Test
    void n11_localConstantDeclaredInBodyNotUnresolved() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Files.writeString(src.resolve("X.java"), "class X {}\n");

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> type = entry.model().getAllTypes().stream().findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, type, "int LIMIT = 10;\nreturn new int[LIMIT];");

        assertTrue(result.unresolvedTypes().isEmpty(),
                "local constant must not be unresolved, got: " + result.unresolvedTypes());
        mgr.remove(entry.name());
    }

    /** N11 regression guard: a real project type in the same body is still detected. */
    @Test
    void n11_realTypeAlongsideOwnConstantStillDetected() throws Exception {
        Path src = tempDir.resolve("src");
        Files.createDirectories(src.resolve("com/pkg/model"));
        Files.createDirectories(src.resolve("com/pkg/app"));
        Files.writeString(src.resolve("com/pkg/model/Service.java"), """
            package com.pkg.model;
            class Service {
                String getName() { return "Service"; }
            }
            """);
        Files.writeString(src.resolve("com/pkg/app/Client.java"), """
            package com.pkg.app;
            class Client {}
            """);

        ProjectManager mgr = new ProjectManager();
        ProjectEntry entry = mgr.load(src.toString(), null, null, true, true);
        CtType<?> client = entry.model().getAllTypes().stream()
                .filter(t -> t.getSimpleName().equals("Client"))
                .findFirst().orElseThrow();

        AutoImportResolver resolver = new AutoImportResolver();
        var result = resolver.resolve(entry, client,
                "int SIZE = 3;\nreturn new Service().getName() + SIZE;");

        assertTrue(result.unresolvedTypes().isEmpty(),
                "got unresolved: " + result.unresolvedTypes());
        assertTrue(result.importsToAdd().contains("com.pkg.model.Service"),
                "project type must still yield an import, got: " + result.importsToAdd());
        mgr.remove(entry.name());
    }
}
