# Bug: Lite printer detaches a trailing line comment from its line when a member is inserted after it (N131 in rewisp)

- **Date:** 2026-12-22
- **Status:** fixed in jc (2026-12-22, feature/repo-split-four-levels): trailing comments are attached
  to the preceding member as a raw slice (`FieldDecl/MethodDecl/TypeDecl.trailingComment`, incl. the
  gap) and printed verbatim after the member; own-line comments before the closing '}' are kept as
  `TypeDecl.closingComments`; EOF leftovers as `LiteCompilationUnit.closingComments`. Regression:
  `JavaLitePrinterNGTest.trailingCommentStaysOnItsLineWhenMemberIsInserted` + mirror fixture
  `test_assets/assets/lite_mirrors/TrailingCommentOnMember.java`. jc suite 466/466.
- **Severity:** low (cosmetic — comment is preserved, but moves to its own line below the inserted member)
- **Source:** rewisp sandbox roundtrip 2026-12-22 (byte-exact diff check), rewisp `docs/bugs/2026-12-22-lite-splice-detaches-trailing-comment.md`
- **Component:** `de.jare.javaparser.lite.JavaLitePrinter` (comment trivia attachment/printing)

## Current behavior
Source:
```java
public class A {
    private int value = 1;
    private String label = "a";   // trailing comment
}
```
After `addField(A, count)` (rewisp mutates the lite model and calls `JavaLitePrinter.print(unit)`):
```java
public class A {
    private int value = 1;
    private String label = "a";
    private int count = 0;
    // trailing comment
}
```
The comment was trailing on the `label` line but ends up on its own line *below* the inserted field.
Comments at other positions (file/block level above) stay byte-exact.

## Expected behavior
A trailing line comment stays at the end of its original line when a member is inserted after that
member (insert before the line end, or move the comment to the end of the inserted member's line).
