# Bug: Eine malformed JSON-Zeile auf stdin killt den SDK-Reader-Thread — Server verarbeitet danach keine Requests mehr und quittiert EOF nicht (N130)

- **Datum:** 2026-12-22
- **Status:** behoben 2026-12-22 — Fix siehe CHANGELOG
- **Schwere:** hoch (Server hängt danach: keine weitere Eingabe wird verarbeitet, stdin-EOF wird nicht signalisiert, Prozess beendet sich nicht)
- **Quelle:** Sandbox-Test 2026-12-22 — Zeile mit ungültigem Escape (`\*`) im tools/call: `McpTransport - Error processing inbound message ... Unrecognized character escape '*'`; danach weder weitere Requests noch EOF-Signal.

## Ist-Verhalten
Ein einzelnes unparsebares JSON-RPC-Frame lässt die Exception den Reader-Loop der StdioServerTransportProvider sterben. Danach: keine weitere Dispatch, kein EofSignalingInputStream-Signal, Prozess lebt ewig (bis Client killt).

## Erwartetes Verhalten
Malformed Frames werden als JSON-RPC Parse-Error-Response (`-32700`) beantwortet und der Reader-Loop läuft weiter; EOF wird unabhaengig davon signalisiert.
