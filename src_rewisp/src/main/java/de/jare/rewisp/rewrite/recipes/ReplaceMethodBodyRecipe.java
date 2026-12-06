/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.rewrite.recipes;

import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.tree.Comment;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.Statement;

import java.util.ArrayList;
import java.util.List;

/**
 * OpenRewrite recipe for replacing the entire method body.
 * Replaces the Spoon-based edit implementation (Spoon remains responsible for the pre-analysis).
 *
 * <p>Match logic: class name + method name (+ optional signature with erasure-reduced
 * parameters). The new body is inserted via JavaTemplate at the replaceBody coordinate —
 * that replaces line-based brace search and CR offset math.</p>
 *
 * <p>Supports no-arg constructor + setters for reflective instantiation.</p>
 *
 * @author Janusch Rentenatus
 */
public class ReplaceMethodBodyRecipe extends Recipe {

    private String className;
    private String methodName;
    /** Comma-separated parameter types (optional, for disambiguation). */
    private String signature;
    private String newBody;
    /** Comma-separated FQN import list (resolved by the Spoon pre-analysis). */
    private String imports;
    /**
     * Optional OpenRewrite MethodMatcher pattern (e.g. "com.foo.Bar#write(..)" or "#compute()").
     * When set, it replaces the className/methodName/signature matching: one recipe hits N
     * matching methods project-wide (used by transform_project).
     */
    private String pattern;

    /** No-arg constructor for reflective instantiation by the RewriteEngine. */
    public ReplaceMethodBodyRecipe() {
    }

    /**
     * Creates a new ReplaceMethodBodyRecipe.
     *
     * @param className the fully qualified class name
     * @param methodName the name of the method
     * @param signature optional: comma-separated parameter types
     * @param newBody the new method body (without curly braces)
     */
    public ReplaceMethodBodyRecipe(String className, String methodName, String signature, String newBody) {
        this.className = className;
        this.methodName = methodName;
        this.signature = signature;
        this.newBody = newBody;
    }

    // ========== Setter für die Reflexions-Instanziierung ==========

    public void setClassName(String className) { this.className = className; }
    public void setMethodName(String methodName) { this.methodName = methodName; }
    public void setSignature(String signature) { this.signature = signature; }
    public void setNewBody(String newBody) { this.newBody = newBody; }
    public void setImports(String imports) { this.imports = imports; }
    public void setPattern(String pattern) { this.pattern = pattern; }

    // ========== Getter ==========

    public String getClassName() { return className; }
    public String getMethodName() { return methodName; }
    public String getSignature() { return signature; }
    public String getNewBody() { return newBody; }
    public String getImports() { return imports; }
    public String getPattern() { return pattern; }

    @Override
    public String getDisplayName() {
        return "Replace body of " + methodName + " in " + className;
    }

    @Override
    public String getDescription() {
        return "Replaces the entire body of method " + methodName + " in class " + className + ".";
    }

    /**
     * {@code newBody} is required: without it the body would be silently replaced by "{}"
     * (data loss). In particular {@code body} — the parameter name AddMethodRecipe uses —
     * is NOT an alias here; an external YAML with {@code body:} fails validation instead of
     * emptying the method.
     */
    @Override
    public org.openrewrite.Validated<Object> validate() {
        if (newBody == null) {
            return new org.openrewrite.Validated.Invalid<>("newBody", null,
                    "newBody is required — 'body' is not an alias for it; "
                            + "without newBody the method body would be silently emptied", null);
        }
        return super.validate();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new JavaIsoVisitor<ExecutionContext>() {

            @Override
            public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                J.MethodDeclaration m = super.visitMethodDeclaration(method, ctx);
                J.ClassDeclaration enclosing = RecipeSupport.enclosingClass(getCursor());
                // Methoden in anonymen inneren Klassen (new X() { ... }): enclosing == null,
                // das Anonymous-Class-Pendant matcht gegen J.NewClass bzw. Outer$N
                J.NewClass anonymous = enclosing == null ? RecipeSupport.enclosingAnonymousClass(getCursor()) : null;
                if (pattern != null && !pattern.isBlank()) {
                    // Pattern-Modus (transform_project): MethodMatcher decides, N targets per run.
                    // Ist className gesetzt, schränkt er den Pattern ein — sonst trifft ein
                    // Wildcard-Pattern wie "*#getX(..)" gleichnamige Methoden in ALLEN Klassen.
                    if (enclosing != null) {
                        if (className != null && !className.isBlank() && !matchesClass(enclosing)) {
                            return m;
                        }
                        if (!RecipeSupport.matchesPattern(m, enclosing, pattern)) {
                            return m;
                        }
                    } else if (anonymous != null) {
                        if (className != null && !className.isBlank()
                                && !RecipeSupport.matchesAnonymousClassName(className, getCursor())) {
                            return m;
                        }
                        if (!RecipeSupport.matchesPattern(m, anonymous, pattern)) {
                            return m;
                        }
                    } else {
                        return m;
                    }
                } else {
                    if (methodName == null || !methodName.equals(m.getSimpleName())) {
                        return m;
                    }
                    boolean classMatch = enclosing != null
                            ? matchesClass(enclosing)
                            : anonymous != null && RecipeSupport.matchesAnonymousClassName(className, getCursor());
                    if (!classMatch) {
                        return m;
                    }
                    List<String> sigParams = splitSignature();
                    if (!sigParams.isEmpty() && !signatureMatches(m, sigParams)) {
                        return m;
                    }
                }
                if (m.getBody() == null) {
                    return m; // abstrakt/interface — Tool validiert das vorab
                }

                // maybeAddImport(fqn) = onlyIfReferenced=true wuerde den Import unterschlagen,
                // sobald der Simple Name im RAW-Projekt unattribuiert ist (N43) — daher false.
                for (String fqn : splitImports()) {
                    maybeAddImport(fqn, false);
                }

                JavaTemplate.Builder builder = JavaTemplate.builder(normalizedBody(m));
                for (String fqn : splitImports()) {
                    builder = builder.imports(fqn);
                }
                J.MethodDeclaration replaced = builder.build().apply(getCursor(), m.getCoordinates().replaceBody());
                // Hardening: Der Body-Wechsel darf die Methodendeklaration niemals verlieren
                if (replaced == null || !replaced.getSimpleName().equals(m.getSimpleName())) {
                    return m;
                }
                return fixBodyCommentIndentation(replaced, bodyIndent(m));
            }

            /**
             * JavaTemplate strippt die Einrückung des Template-Strings; Kommentar-Zeilen landen
             * deshalb in Spalte 0. Nach dem Substitute wird das Whitespace vor jedem Kommentar
             * (Statement-Präfix bzw. Suffix des vorherigen Kommentars) auf die Body-Einrückung
             * gesetzt (top-level + verschachtelte Blöcke).
             */
            private static J.MethodDeclaration fixBodyCommentIndentation(J.MethodDeclaration m, String indent) {
                if (m.getBody() == null || indent.isEmpty()) {
                    return m;
                }
                List<Statement> fixed = new ArrayList<>();
                for (Statement st : m.getBody().getStatements()) {
                    fixed.add(fixStatementComments(st, indent));
                }
                return m.withBody(m.getBody().withStatements(fixed));
            }

            private static Statement fixStatementComments(Statement st, String indent) {
                Space p = st.getPrefix();
                Statement s = st;
                if (!p.getComments().isEmpty()) {
                    p = p.withWhitespace(ensureIndent(p.getWhitespace(), indent));
                    List<Comment> comments = new ArrayList<>(p.getComments());
                    for (int i = 1; i < comments.size(); i++) {
                        Comment prev = comments.get(i - 1);
                        comments.set(i - 1, prev.withSuffix(ensureIndent(prev.getSuffix(), indent)));
                    }
                    s = s.withPrefix(p.withComments(comments));
                }
                if (s instanceof J.Block b) {
                    List<Statement> inner = new ArrayList<>();
                    for (Statement is : b.getStatements()) {
                        inner.add(fixStatementComments(is, indent + "    "));
                    }
                    s = b.withStatements(inner);
                }
                return s;
            }

            private static String ensureIndent(String ws, String indent) {
                int nl = ws.lastIndexOf('\n');
                return (nl >= 0 ? ws.substring(0, nl + 1) : "\n") + indent;
            }

            /** The whitespace the original body statements are indented with (after the last newline). */
            private static String bodyIndent(J.MethodDeclaration m) {
                String ws = "";
                if (m.getBody() != null) {
                    if (!m.getBody().getStatements().isEmpty()) {
                        ws = m.getBody().getStatements().get(0).getPrefix().getWhitespace();
                    } else {
                        ws = m.getBody().getPrefix().getWhitespace();
                    }
                }
                int nl = ws.lastIndexOf('\n');
                if (nl >= 0) {
                    ws = ws.substring(nl + 1);
                }
                return ws;
            }

            // ========== Helper ==========

            /**
             * Normalize body: remove the common indentation and the leading whitespace of the
             * first line. Comment indentation is fixed after the template substitution
             * (see {@link #fixBodyCommentIndentation}), because JavaTemplate strips the
             * template's own indentation.
             */
            private String normalizedBody(J.MethodDeclaration m) {
                if (newBody == null || newBody.isBlank()) {
                    // N61: an empty body on a concrete method must be "{}" — ";" would not compile
                    // (abstract/interface methods are skipped above and keep their ";")
                    return "{}";
                }
                return newBody.stripIndent().stripLeading();
            }

            /** Checks the declared class against the className parameter. */
            private boolean matchesClass(J.ClassDeclaration c) {
                return RecipeSupport.matchesClass(className, c);
            }

            /** Compares the method parameters with the signature (erasure-reduced). */
            private boolean signatureMatches(J.MethodDeclaration m, List<String> sigParams) {
                // Bevorzugt über die Typ-Attribution: varargs erscheinen dort als "int[]"
                if (m.getMethodType() != null && m.getMethodType().getParameterTypes() != null) {
                    var paramTypes = m.getMethodType().getParameterTypes();
                    if (paramTypes.size() == sigParams.size()) {
                        boolean allMatch = true;
                        for (int i = 0; i < sigParams.size(); i++) {
                            String expected = RecipeSupport.eraseType(sigParams.get(i));
                            String actual = javaTypeName(paramTypes.get(i));
                            if (!actual.equals(expected)) {
                                allMatch = false;
                                break;
                            }
                        }
                        if (allMatch) {
                            return true;
                        }
                    }
                }
                // Fallback: Quelltext-Vergleich der Type-Expressions
                List<Statement> params = m.getParameters();
                int paramCount = params == null ? 0 : params.size();
                if (paramCount != sigParams.size()) {
                    return false;
                }
                for (int i = 0; i < sigParams.size(); i++) {
                    String expected = RecipeSupport.eraseType(sigParams.get(i));
                    String actual = "";
                    if (params.get(i) instanceof J.VariableDeclarations vd
                            && vd.getTypeExpression() != null) {
                        actual = RecipeSupport.eraseType(vd.getTypeExpression().toString());
                    }
                    if (!actual.equals(expected)) {
                        return false;
                    }
                }
                return true;
            }

            /** Simple name of a JavaType (FQN → ClassName, primitive → keyword). */
            private static String javaTypeName(org.openrewrite.java.tree.JavaType type) {
                if (type == null) return "";
                if (type instanceof org.openrewrite.java.tree.JavaType.FullyQualified fqt) {
                    return RecipeSupport.eraseType(fqt.getClassName());
                }
                if (type instanceof org.openrewrite.java.tree.JavaType.Primitive prim) {
                    return prim.getClassName();
                }
                return RecipeSupport.eraseType(type.toString());
            }

            private List<String> splitSignature() {
                return RecipeSupport.splitTopLevel(signature);
            }

            private List<String> splitImports() {
                return RecipeSupport.splitImports(imports);
            }
        };
    }
}
