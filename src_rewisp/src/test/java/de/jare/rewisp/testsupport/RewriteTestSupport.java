/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.testsupport;

import de.jare.rewisp.rewrite.RewriteEngine;

/**
 * Test-Unterstützung für die Edit-Tools. Nach dem harten Schnitt auf REWRITE Lite gibt es keinen
 * OpenRewrite-Engine mehr in der Edit-Schicht — die Tools laufen auf dem Lite-Modell
 * ({@code de.jare.javaparser.lite}); der Engine-Parameter ist nur noch ein unbenutztes Seam und
 * bleibt in Tests {@code null}.
 *
 * @author Janusch Rentenatus
 */
public final class RewriteTestSupport {

    private RewriteTestSupport() {
    }

    /**
     * Liefert {@code null} — nach dem REWRITE-Lite-Cutover existiert keine Engine-Implementierung mehr;
     * die Edit-Tools benötigen sie nicht.
     */
    public static RewriteEngine newEngine() {
        return null;
    }
}
