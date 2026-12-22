/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.util;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.json.JsonMapper;

/**
 * N130: Line-Guard fuer den MCP-stdio-Input. Das SDK liest zeilenweise JSON-RPC; eine einzelne
 * malformed Zeile liess bisher die Parse-Exception den Reader-Thread sterben — danach wurde
 * nichts mehr verarbeitet und stdin-EOF nicht mehr signalisiert (Server hing ewig).
 *
 * Dieser Stream liest zeilenweise vor, validiert jede Zeile als JSON und:
 * <ul>
 *   <li>gültige Zeilen gehen byte-exact weiter,</li>
 *   <li>ungültige Zeilen werden mit einer JSON-RPC-Parse-Error-Response ({@code -32700}) auf
 *       stdout beantwortet und übersprungen — der Reader-Loop läuft weiter.</li>
 * </ul>
 * EOF wird unverändert durchgereicht (EofSignalingInputStream signalisiert dann wie gehabt).
 */
public final class JsonLineGuardInputStream extends FilterInputStream {

    private static final Logger LOG = LoggerFactory.getLogger(JsonLineGuardInputStream.class);
    private static final int MAX_LINE_BYTES = 16 * 1024 * 1024;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private byte[] pending = new byte[0];
    private int pendingPos = 0;
    private boolean eof = false;

    public JsonLineGuardInputStream(InputStream in) {
        super(in);
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n <= 0 ? n : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        while (pendingPos >= pending.length && !eof) {
            fillNextLine();
        }
        if (pendingPos >= pending.length) return -1;
        int n = Math.min(len, pending.length - pendingPos);
        System.arraycopy(pending, pendingPos, b, off, n);
        pendingPos += n;
        return n;
    }

    /** Liest Zeilen vom Roh-Stream; gueltige Zeilen landen im Puffer, ungueltige werden als
     *  -32700 beantwortet und uebersprungen (Schleife statt Rekursion). */
    private void fillNextLine() throws IOException {
        while (true) {
            java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
            int c;
            boolean sawNewline = false;
            while ((c = in.read()) != -1) {
                line.write(c);
                if (c == '\n') { sawNewline = true; break; }
                if (line.size() > MAX_LINE_BYTES) break;
            }
            if (line.size() == 0) { eof = true; return; }
            byte[] raw = line.toByteArray();
            String text = new String(raw, StandardCharsets.UTF_8).trim();
            boolean valid = false;
            if (!text.isEmpty() && line.size() <= MAX_LINE_BYTES) {
                try {
                    MAPPER.readTree(text);
                    valid = true;
                } catch (Exception parseError) {
                    valid = false;
                }
            }
            if (valid) {
                pending = raw;
                pendingPos = 0;
                return;
            }
            LOG.warn("N130: malformed JSON-RPC line ({} bytes) skipped, answering -32700", raw.length);
            answerParseError(text.isEmpty() ? "empty line" : abbreviate(text));
            if (!sawNewline && line.size() > MAX_LINE_BYTES) {
                // Ueberlange Zeile: Rest bis zum naechsten Newline verwerfen
                while ((c = in.read()) != -1) {
                    if (c == '\n') break;
                }
            }
            if (!sawNewline && line.size() == 0) { eof = true; return; }
            // naechste Zeile pruefen
        }
    }

    private static String abbreviate(String text) {
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
    }

    /** Schreibt die JSON-RPC-Parse-Error-Response atomar auf stdout (ein Write + flush). */
    private static void answerParseError(String detail) {
        String msg = "Parse error: malformed JSON-RPC frame skipped (" + detail.replace("\"", "'") + ")";
        String resp = "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32700,\"message\":"
                + quote(msg) + "}}\n";
        synchronized (System.out) {
            try {
                System.out.write(resp.getBytes(StandardCharsets.UTF_8));
                System.out.flush();
            } catch (IOException e) {
                LOG.warn("N130: could not write parse-error response: {}", e.getMessage());
            }
        }
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.append('"').toString();
    }
}
