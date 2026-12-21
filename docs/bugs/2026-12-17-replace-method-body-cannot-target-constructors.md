# Bug: `replace_method_body` kann Konstruktoren nicht adreschieren (METHOD_NOT_FOUND)

- **Datum:** 2026-12-17
- **Status:** offen
- **Schwere:** mittel (Konstruktor-Änderungen — z. B. weiteres Feld im Ctor zuweisen — sind per rewisp nicht machbar)
- **Reproduziert mit:** Projekt `jc` (git_jsonCasted), `JsonModelCloner`: Umbau des Konstruktors auf 3 Args inkl. `mode`.

## Ist-Verhalten

`replace_method_body({ methodName: "JsonModelCloner", signature: "JsonModel, JsonModel", ... })` schlägt fehl mit:

```
METHOD_NOT_FOUND: No method named 'JsonModelCloner' found in class JsonModelCloner   (traceId t10dfa)
```

Konstruktoren werden im Methoden-Index nicht als Methoden geführt; `add_method` mit methodName = Klassenname erzeugt stattdessen eine Methode.

## Erwartetes Verhalten

`replace_method_body` (und ggf. `add_method`) sollten Konstruktoren als Ziel akzeptieren — per `scope: "constructor"` oder automatisch, wenn methodName == simple class name. Workaround heute: Datei direkt schreiben (write_file) + `reload_java_project`.
