# Bug: Lite-Parser — Mehrfach-Deklarationen (`int x, y;`) werden zum ERROR-Knoten / Initializer frisst `,`

- **Datum:** 2026-12-21
- **Status:** gefixt in jc (`JavaLiteParserService.parseMember` + neuer Helfer `readInitializerAtDepthZero`), jc-Suite 435/435; Tests `JavaLiteParserNGTest.multiDeclarationFieldsParseAsSeparateDecls` / `...SurvivePrintRoundtrip`
- **Schwere:** mittel (Datenverlust im Signaturbaum: beide Deklarationen verschwanden)
- **Reproduziert mit:** jc `de.jare.javaparser.lite.JavaLiteParserService.parse`, Quelle:

  ```java
  class C {
      int x, y;                 // -> ERROR-Knoten, x UND y fehlen im Modell
      String s = "a", t;        // -> "a", t landet komplett im Initializer von s, t existiert nicht
      void m() { int l1, l2 = 3; }  // ok — Methoden-Body ist opaker bodyRaw
  }
  ```

## Ist-Verhalten (vor Fix)

`parseMember` las genau einen Feldnamen und erwartete dann `=` oder `;`. Bei `int x, y;` schlug
`expectSymbol(";")` fehl → die gesamte Deklaration wurde als `ErrorNode` in `TypeDecl.errors`
abgelegt (unit-level `errors` blieb leer). Bei `String s = "a", t;` las
`readUntilSemicolonAtDepthZero()` bis zum `;` — der Initializer von `s` enthielt `"a", t`,
`t` war im Modell nicht vorhanden (stiller Fehlparse, kein ErrorNode).

## Erwartetes Verhalten (Fix)

Typ wird einmal gelesen, dann Schleife über Deklaratoren `name (= init)? (',' name (= init)?)* ';'`
— ein `FieldDecl` pro Deklarator, geteilt: Typ/Modifier/Annotationen (kopiert), eigener Name/Initializer.
`readInitializerAtDepthZero()` stoppt an `,` ODER `;` auf Depth 0 (Klammern/Klammern/Arrays/Lambdas
über Depth getrackt) und konsumiert **keines** der beiden Zeichen — die Schleife entscheidet.
Druck normalisiert auf einen Deklarator pro Zeile (deterministischer Printer, Modell ist Wahrheit).

## Hinweise für rewisp

- Lokale Mehrfachdeklarationen in Methodenrümpfen sind unkritisch (bodyRaw opak).
- Enum-Konstanten (`A, B;`) hatten einen eigenen Pfad und waren nie betroffen.
