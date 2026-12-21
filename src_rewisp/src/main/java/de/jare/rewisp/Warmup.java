/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import spoon.Launcher;
import spoon.support.compiler.VirtualFile;

/**
 * Warms up the REWRITE-Lite parser and Spoon in the background at server start. Measured: the first
 * edit of a JVM costs ~12 s of startup time, each subsequent one ~2.5 s. With warmup, the startup cost no
 * longer hits the AI agent's first edit. Can be disabled with {@code -Dwarmup=false}.
 *
 * @author Janusch Rentenatus
 */
public final class Warmup {

    private static final Logger LOG = LoggerFactory.getLogger(Warmup.class);

    private Warmup() {
    }

    /** Starts warmup in a daemon thread; {@code null} when it is switched off. */
    public static Thread start() {
        if (!Boolean.parseBoolean(System.getProperty("warmup", "true"))) return null;
        Thread t = new Thread(Warmup::run, "rewisp-warmup");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** Runs the warmup synchronously. @return true when all parts ran without errors */
    public static boolean run() {
        long start = System.currentTimeMillis();
        boolean ok = true;
        try {
            // REWRITE-Lite parser vorwaermen (kein OpenRewrite mehr in der Edit-Schicht)
            de.jare.javaparser.lite.JavaLiteParserService.parse("class Warmup { int f() { return 1; } }");
            de.jare.javaparser.lite.JavaLitePrinter.print(
                    de.jare.javaparser.lite.JavaLiteParserService.parse("class Warmup { int f() { return 1; } }"));
        } catch (Exception | LinkageError e) {
            ok = false;
            LOG.debug("Lite parser warm-up failed: {}", e.getMessage());
        }
        try {
            Launcher launcher = new Launcher();
            launcher.getEnvironment().setNoClasspath(true);
            launcher.addInputResource(new VirtualFile("class Warmup { int f() { return 1; } }", "Warmup.java"));
            launcher.buildModel();
        } catch (Exception | LinkageError e) {
            ok = false;
            LOG.debug("Spoon warm-up failed: {}", e.getMessage());
        }
        LOG.info("Warm-up finished in {} ms (ok={})", System.currentTimeMillis() - start, ok);
        return ok;
    }
}
