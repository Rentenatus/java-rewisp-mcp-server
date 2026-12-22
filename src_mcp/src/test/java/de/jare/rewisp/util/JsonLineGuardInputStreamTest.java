/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** N130: malformed JSON-Zeilen werden als -32700 beantwortet und uebersprungen, gueltige passieren byte-exact. */
class JsonLineGuardInputStreamTest {

    @Test
    void malformedLineIsSkippedWithParseErrorAndValidLinesPassThrough() throws Exception {
        String good1 = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}\n";
        String bad = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":\"oops\\*\"}\n";
        String good2 = "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}\n";
        byte[] input = (good1 + bad + good2).getBytes(StandardCharsets.UTF_8);

        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            InputStream guard = new JsonLineGuardInputStream(new ByteArrayInputStream(input));
            ByteArrayOutputStream read = new ByteArrayOutputStream();
            byte[] buf = new byte[7]; // klein, damit read()-Grenzen getestet werden
            int n;
            while ((n = guard.read(buf, 0, buf.length)) != -1) {
                read.write(buf, 0, n);
            }
            assertEquals(good1 + good2, read.toString(StandardCharsets.UTF_8),
                    "nur gueltige Zeilen duerfen durchgereicht werden");
            String answered = captured.toString(StandardCharsets.UTF_8);
            assertTrue(answered.contains("-32700"), "Parse-Error-Response erwartet: " + answered);
            assertTrue(answered.contains("\"id\":null"), answered);
        } finally {
            System.setOut(originalOut);
        }
    }

    @Test
    void eofPropagates() throws Exception {
        InputStream guard = new JsonLineGuardInputStream(
                new ByteArrayInputStream("{\"a\":1}\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals('{', guard.read());
        ByteArrayOutputStream rest = new ByteArrayOutputStream();
        int n;
        byte[] buf = new byte[64];
        while ((n = guard.read(buf, 0, buf.length)) != -1) {
            rest.write(buf, 0, n);
        }
        assertEquals("\"a\":1}\n", rest.toString(StandardCharsets.UTF_8));
    }
}
