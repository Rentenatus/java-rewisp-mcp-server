# Unhandlichkeit: offene Transaktion überlebt `reload_java_project` — nächster `begin_transaction` schlägt fehl

- **Severity:** LOW — verwirrende Fehlermeldung, kein Datenverlust
- **Server:** v1.1.3, beobachtet 2026-12-06

## Repro

1. `begin_transaction({})` → ok
2. `reload_java_project({name: "wjj"})` → ok
3. `begin_transaction({})` → DOMAIN_ERROR: „A transaction is already active. Call commit_transaction or rollback_transaction first.“ (traceId t85c7)

## Expected

Reload beendet (oder commit/rollback) die offene TX, oder `begin_transaction` nach einem Reload ist idempotent/überschreibt mit Hinweis.

## Actual

Die TX bleibt aktiv; der Aufrufer muss erst `rollback_transaction`/`commit_transaction` raten.

## Workaround

Vor jedem `begin_transaction` vorsorglich `rollback_transaction({})` im try/catch.
