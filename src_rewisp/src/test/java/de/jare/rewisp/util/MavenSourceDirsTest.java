/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */

package de.jare.rewisp.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.BuildDetector;

/**
 * AP-5.28: uniform source-root classification — Maven multi-module projects expose the
 * {@code src/main/java} of the root and of every module, exactly like
 * {@link ProjectBuildHelpers#gradleSourceDirs(Path)} does for Gradle.
 *
 * @author Janusch Rentenatus
 */
class MavenSourceDirsTest {

    private static void java(Path file, String cls) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "package p;\npublic class " + cls + " {}\n");
    }

    private static Path project(Path dir) throws Exception {
        Files.writeString(dir.resolve("pom.xml"), "<project><modules><module>module-a</module></modules></project>\n");
        java(dir.resolve("src/main/java/p/Root.java"), "Root");
        java(dir.resolve("src/test/java/p/RootTest.java"), "RootTest");
        Files.createDirectories(dir.resolve("module-a"));
        Files.writeString(dir.resolve("module-a/pom.xml"), "<project/>\n");
        java(dir.resolve("module-a/src/main/java/p/ModA.java"), "ModA");
        java(dir.resolve("module-a/src/test/java/p/ModATest.java"), "ModATest");
        java(dir.resolve("module-a/target/generated/p/Gen.java"), "Gen");
        Files.createDirectories(dir.resolve("docs/src/main/java")); // kein Modul: kein pom.xml
        return dir;
    }

    private static BuildDetector.BuildInfo buildInfo(BuildDetector.BuildType type, Path root) {
        return new BuildDetector.BuildInfo(type, "test", root, List.of());
    }

    @Test
    void mavenSourceDirsAreTheMainDirsOfRootAndModules(@TempDir Path tmp) throws Exception {
        Path dir = project(tmp);

        List<Path> dirs = ProjectBuildHelpers.mavenSourceDirs(dir);

        assertEquals(Set.of(dir.resolve("src/main/java"), dir.resolve("module-a/src/main/java")),
                Set.copyOf(dirs), dirs.toString());
    }

    @Test
    void findSourceDirsUsesModuleRootsForMaven(@TempDir Path tmp) throws Exception {
        Path dir = project(tmp);

        List<Path> dirs = ProjectBuildHelpers.findSourceDirs(dir, buildInfo(BuildDetector.BuildType.MAVEN, dir));

        assertEquals(Set.of(dir.resolve("src/main/java"), dir.resolve("module-a/src/main/java")),
                Set.copyOf(dirs), dirs.toString());
    }

    @Test
    void findSourceDirsUsesModuleRootsForGradle(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("gradle-proj");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("build.gradle"), "plugins { id 'java' }\n");
        java(dir.resolve("src/main/java/p/Root.java"), "Root");
        Files.createDirectories(dir.resolve("module-b"));
        Files.writeString(dir.resolve("module-b/build.gradle"), "plugins { id 'java' }\n");
        java(dir.resolve("module-b/src/main/java/p/ModB.java"), "ModB");

        List<Path> dirs = ProjectBuildHelpers.findSourceDirs(dir, buildInfo(BuildDetector.BuildType.GRADLE, dir));

        assertEquals(Set.of(dir.resolve("src/main/java"), dir.resolve("module-b/src/main/java")),
                Set.copyOf(dirs), dirs.toString());
    }

    @Test
    void findSourceDirsMavenFallsBackToSingleRoot(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("maven-single");
        Files.createDirectories(dir.resolve("src/main/java/p"));
        // no pom.xml anywhere: mavenSourceDirs still contains the root (dir.equals(root))
        java(dir.resolve("src/main/java/p/Only.java"), "Only");
        List<Path> dirs = ProjectBuildHelpers.findSourceDirs(dir, buildInfo(BuildDetector.BuildType.MAVEN, dir));

        assertTrue(dirs.contains(dir.resolve("src/main/java")), dirs.toString());
    }

    @Test
    void mavenSourceDirsIncludesCustomSourceDirectoryAndBuildHelperRoots(@TempDir Path tmp) throws Exception {
        // wjj-Layout: <sourceDirectory>src</sourceDirectory> + build-helper add-source src_jh
        // und ${project.basedir}/../shared/src — alles ohne src/main/java
        Path dir = tmp.resolve("wjj-like");
        Files.createDirectories(dir.resolve("module-a"));
        Files.writeString(dir.resolve("pom.xml"), "<project><modules><module>module-a</module></modules></project>\n");
        Files.writeString(dir.resolve("module-a/pom.xml"), "<project><build>"
                + "<sourceDirectory>src</sourceDirectory>"
                + "<testSourceDirectory>src_test</testSourceDirectory>"
                + "<plugins><plugin>"
                + "<groupId>org.codehaus.mojo</groupId><artifactId>build-helper-maven-plugin</artifactId>"
                + "<executions>"
                + "<execution><id>add-source</id><goals><goal>add-source</goal></goals>"
                + "<configuration><sources><source>src_jh</source>"
                + "<source>${project.basedir}/../shared/src</source></sources></configuration></execution>"
                + "<execution><id>add-test-source</id><goals><goal>add-test-source</goal></goals>"
                + "<configuration><sources><source>src_test</source></sources></configuration></execution>"
                + "</executions>"
                + "</plugin></plugins>"
                + "</build></project>\n");
        java(dir.resolve("module-a/src/p/A.java"), "A");
        java(dir.resolve("module-a/src_jh/p/Jh.java"), "Jh");
        java(dir.resolve("shared/src/p/Shared.java"), "Shared");
        java(dir.resolve("module-a/src_test/p/ATest.java"), "ATest");

        List<Path> dirs = ProjectBuildHelpers.mavenSourceDirs(dir);

        assertTrue(dirs.contains(dir.resolve("module-a/src")), dirs.toString());
        assertTrue(dirs.contains(dir.resolve("module-a/src_jh")), dirs.toString());
        assertTrue(dirs.contains(dir.resolve("shared/src").normalize()), dirs.toString());
        // Testquellen bleiben ausgeschlossen
        assertTrue(dirs.stream().noneMatch(p -> p.endsWith("src_test")), dirs.toString());
    }

    @Test
    void testSourceDirs_wjjLayout_customSourceDirectoryAndTestDir(@TempDir Path tmp) throws Exception {
        // wjj-Layout: <sourceDirectory>src</sourceDirectory> + <testSourceDirectory>test</testSourceDirectory>
        Path dir = tmp.resolve("wjj-like");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pom.xml"), "<project><build>"
                + "<sourceDirectory>src</sourceDirectory><testSourceDirectory>test</testSourceDirectory>"
                + "</build></project>\n");
        Files.createDirectories(dir.resolve("src/p"));
        Files.createDirectories(dir.resolve("test/p"));

        List<Path> dirs = ProjectBuildHelpers.testSourceDirs(dir,
                new BuildDetector.BuildInfo(BuildDetector.BuildType.MAVEN, "maven", dir, List.of()));

        assertEquals(List.of(dir.resolve("test")), dirs, dirs.toString());
    }

    @Test
    void testSourceDirs_mavenDefault_srcTestJava(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("maven-default");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pom.xml"), "<project/>\n");
        Files.createDirectories(dir.resolve("src/test/java/p"));

        List<Path> dirs = ProjectBuildHelpers.testSourceDirs(dir,
                new BuildDetector.BuildInfo(BuildDetector.BuildType.MAVEN, "maven", dir, List.of()));

        assertEquals(List.of(dir.resolve("src/test/java")), dirs, dirs.toString());
    }
}
