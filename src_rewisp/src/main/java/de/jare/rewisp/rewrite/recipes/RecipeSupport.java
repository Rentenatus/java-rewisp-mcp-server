/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.rewrite.recipes;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.openrewrite.Cursor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.tree.J;

/**
 * Shared helper methods of the recipes (signature parsing), so they are not
 * copied slightly differently in every recipe.
 *
 * @author Janusch Rentenatus
 */
public final class RecipeSupport {

    private RecipeSupport() {
    }

    /**
     * Matches a method declaration against an OpenRewrite MethodMatcher pattern
     * (e.g. {@code "com.foo.Bar#write(..)"} or {@code "#compute()"}). An invalid pattern throws
     * IllegalArgumentException — the operations layer validates the {@code pattern} parameter
     * early (INVALID_PARAMS), so a typo can never silently match nothing.
     */
    public static boolean matchesPattern(J.MethodDeclaration method, J.ClassDeclaration enclosing, String pattern) {
        if (pattern == null || pattern.isBlank()) {
            return false;
        }
        return new MethodMatcher(pattern).matches(method, enclosing);
    }

    /**
     * Pattern match for a method inside an anonymous class body ({@code new X() { ... }}):
     * delegates to {@link MethodMatcher#matches(J.MethodDeclaration, J.NewClass)} and falls back
     * to a wildcard-type/name comparison when the types are unattributed (noclasspath).
     */
    public static boolean matchesPattern(J.MethodDeclaration method, J.NewClass anonymous, String pattern) {
        if (pattern == null || pattern.isBlank()) {
            return false;
        }
        MethodMatcher mm = new MethodMatcher(pattern);
        if (mm.matches(method, anonymous)) {
            return true;
        }
        String p = pattern.trim();
        int hash = p.indexOf('#');
        if (hash < 0) {
            return false;
        }
        String typePart = p.substring(0, hash).trim();
        String methodPart = p.substring(hash + 1).trim();
        String methodName = methodPart.contains("(")
                ? methodPart.substring(0, methodPart.indexOf('(')).trim() : methodPart;
        boolean wildcardType = typePart.isEmpty() || typePart.equals("*")
                || typePart.endsWith(".*") || typePart.equals("..");
        return wildcardType && (methodName.equals("*") || methodName.equals(method.getSimpleName()));
    }

    /**
     * The {@link J.NewClass} whose body the cursor is inside (anonymous class), or {@code null}
     * when the cursor is not inside an anonymous class body.
     */
    public static J.NewClass enclosingAnonymousClass(Cursor cursor) {
        for (Iterator<Object> it = cursor.getPath(); it.hasNext(); ) {
            Object value = it.next();
            if (value instanceof J.NewClass nc && nc.getBody() != null) {
                return nc;
            }
            if (value instanceof J.ClassDeclaration) {
                return null;
            }
        }
        return null;
    }

    /**
     * Matches {@code className} of the form {@code Outer$N} against the anonymous class the cursor
     * is inside: the outer named class must match {@code Outer} and the anonymous class must be the
     * N-th anonymous class (1-based, in source order) of that outer class.
     */
    public static boolean matchesAnonymousClassName(String className, Cursor cursor) {
        int dollar = className == null ? -1 : className.lastIndexOf('$');
        if (dollar <= 0) {
            return false;
        }
        String outerName = className.substring(0, dollar);
        final int num;
        try {
            num = Integer.parseInt(className.substring(dollar + 1));
        } catch (NumberFormatException e) {
            return false;
        }
        J.NewClass anon = enclosingAnonymousClass(cursor);
        if (anon == null) {
            return false;
        }
        J.ClassDeclaration outer = null;
        for (Iterator<Object> it = cursor.getPath(); it.hasNext(); ) {
            Object value = it.next();
            if (value instanceof J.ClassDeclaration c) {
                outer = c;
                break;
            }
        }
        if (outer == null || !matchesClass(outerName, outer)) {
            return false;
        }
        List<J.NewClass> anons = new ArrayList<>();
        outer.accept(new org.openrewrite.java.JavaIsoVisitor<List<J.NewClass>>() {
            @Override
            public J.NewClass visitNewClass(J.NewClass nc, List<J.NewClass> acc) {
                J.NewClass v = super.visitNewClass(nc, acc);
                if (v.getBody() != null) {
                    acc.add(v);
                }
                return v;
            }
        }, anons);
        int idx = anons.indexOf(anon);
        return idx >= 0 && idx + 1 == num;
    }

    /**
     * The directly enclosing class declaration of the cursor. If the cursor is inside the body of an
     * anonymous class ({@code new X() { ... }}), there is no such declaration: {@code null},
     * so that the outer class is not mistakenly treated as the target.
     */
    public static J.ClassDeclaration enclosingClass(Cursor cursor) {
        for (Iterator<Object> it = cursor.getPath(); it.hasNext(); ) {
            Object value = it.next();
            if (value instanceof J.ClassDeclaration c) {
                return c;
            }
            if (value instanceof J.NewClass nc && nc.getBody() != null) {
                return null;
            }
        }
        return null;
    }

    /**
     * Splits a parameter list at top-level commas; commas inside
     * {@code <...>} (e.g. {@code Map<String, Integer>}) do not separate.
     */
    public static List<String> splitTopLevel(String list) {
        List<String> result = new ArrayList<>();
        if (list == null || list.isBlank()) {
            return result;
        }
        int depth = 0;
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < list.length(); i++) {
            char c = list.charAt(i);
            if (c == '<') {
                depth++;
            } else if (c == '>' && depth > 0) {
                depth--;
            }
            if (c == ',' && depth == 0) {
                addIfNotBlank(result, current);
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        addIfNotBlank(result, current);
        return result;
    }

    private static void addIfNotBlank(List<String> target, StringBuilder part) {
        String trimmed = part.toString().trim();
        if (!trimmed.isEmpty()) {
            target.add(trimmed);
        }
    }

    /**
     * Reduces a type name to its simple name: removes generics (also for arrays,
     * {@code List<String>[]} becomes {@code List[]}), the package and normalizes varargs
     * ({@code int...} becomes {@code int[]}).
     */
    public static String eraseType(String type) {
        if (type == null) {
            return "";
        }
        String t = type.trim();
        if (t.endsWith("...")) {
            t = t.substring(0, t.length() - 3).trim() + "[]";
        }
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '<') {
                depth++;
            } else if (c == '>' && depth > 0) {
                depth--;
            } else if (depth == 0) {
                sb.append(c);
            }
        }
        String erased = sb.toString().replace(" ", "");
        int lastDot = erased.lastIndexOf('.');
        return lastDot >= 0 ? erased.substring(lastDot + 1) : erased;
    }

    /**
     * Does the class declaration belong to the target {@code className}? If the type is resolved,
     * ONLY the qualified name decides (N64: a same-named nested class must not match); the simple-name
     * fallback applies only when the type is unresolved (RAW project, no classpath).
     */
    public static boolean matchesClass(String className, J.ClassDeclaration c) {
        if (className == null) {
            return false;
        }
        if (c.getType() != null) {
            return className.equals(c.getType().getFullyQualifiedName());
        }
        return simpleName(className).equals(c.getSimpleName());
    }

    /**
     * Like {@link #matchesClass}, but for a resolved type only by qualified name: same-named classes
     * in other packages are not matched.
     */
    public static boolean matchesClassStrict(String className, J.ClassDeclaration c) {
        if (className == null) {
            return false;
        }
        if (c.getType() != null) {
            return className.equals(c.getType().getFullyQualifiedName());
        }
        return simpleName(className).equals(c.getSimpleName());
    }

    /** Last segment of a qualified name; {@code ""} for {@code null} (AP-8.2: replaces the per-recipe copies). */
    public static String simpleName(String qualified) {
        if (qualified == null) return "";
        return qualified.substring(qualified.lastIndexOf('.') + 1);
    }

    /** Splits the comma-separated import list ({@code "java.util.List, java.util.Map"}); empty for {@code null}. */
    public static List<String> splitImports(String imports) {
        List<String> result = new ArrayList<>();
        if (imports != null && !imports.isBlank()) {
            for (String part : imports.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
        }
        return result;
    }}
