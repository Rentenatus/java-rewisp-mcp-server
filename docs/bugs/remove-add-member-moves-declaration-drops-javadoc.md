# Bug: remove-member + add-field verschiebt Deklaration ans Klassenende und löscht den Javadoc

- **Severity:** MEDIUM — fachlich ok, aber Deklarationsposition und Dokumentation gehen verloren
- **Server:** v1.1.3, beobachtet 2026-12-06

## Repro

Ziel: Konstante `public static final int DEFAULT_SYNC_DELAY_MS = 2000;` (mit Javadoc direkt darüber, oben in der Klasse) auf `400` ändern. Da kein Change-Literal-Rezept greift (siehe `yaml-stock-openrewrite-recipes-silently-noop.md`), Kombination in einem `recipeYaml`:

```yaml
- de.jare.rewisp.rewrite.recipes.RemoveMemberRecipe:
    className: de.jare.tree.ui.ModelViewController
    memberName: DEFAULT_SYNC_DELAY_MS
    scope: field
- de.jare.rewisp.rewrite.recipes.AddFieldRecipe:
    className: de.jare.tree.ui.ModelViewController
    fieldName: DEFAULT_SYNC_DELAY_MS
    modifiers: public static final
    type: int
    initializer: "400"
```

## Expected

Feld bleibt an seiner Position (oben in der Klasse) mit erhaltenem Javadoc, nur der Wert ändert sich.

## Actual

- `RemoveMemberRecipe` entfernt zusammen mit dem Feld auch den direkt darüberhängenden Javadoc (`/** Default debounce ... */`).
- `AddFieldRecipe` hängt das neue Feld **ans Ende der Klasse** an (hinter die letzte Methode), ohne Javadoc:

```java
public class DependenciesPaneController {
    // ... oben fehlt die Konstante samt Kommentar ...
    private void clearStatus() {
        setStatus(" ");
    }
    public static final int DEFAULT_SYNC_DELAY_MS = 400;
}
```

## Workaround

Nach dem Lauf Konstante samt Javadoc manuell wieder an die ursprüngliche Position setzen. Besser wäre serverseitig ein Rezept „ChangeFieldValue/ChangeLiteral“ (Wert ändern ohne remove/add).
