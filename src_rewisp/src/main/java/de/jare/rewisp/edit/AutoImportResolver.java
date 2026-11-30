/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package de.jare.rewisp.edit;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import de.jare.rewisp.analysis.TypeLookup;
import de.jare.rewisp.model.ProjectEntry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import spoon.reflect.declaration.CtType;

/**
 * Resolves type references in a method body against the project's loaded AST
 * and automatically inserts necessary import statements.
 *
 * @author Janusch Rentenatus
 */
public class AutoImportResolver {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AutoImportResolver.class);

    /**
     * Result of import resolution: either resolved imports to add, or
     * unresolved type names that block the edit.
     */
    public record Result(List<String> importsToAdd, List<String> unresolvedTypes) {}

    /**
     * Analyzes a method body for type references that are not resolvable in
     * the current import scope, and searches the project for matching types.
     *
     * @param entry    the loaded project entry
     * @param targetClass the class where the method body will be placed
     * @param bodyText the new method body text
     * @return resolution result with imports to add and/or unresolved types
     */
    public Result resolve(ProjectEntry entry, CtType<?> targetClass, String bodyText) {
        return resolve(entry, targetClass, bodyText, Collections.emptyList());
    }

    /**
     * Analyzes a method body for type references, with an optional list of
     * manually supplied fully-qualified import names. When a potential type's
     * simple name matches the simple name of a manual FQN, the manual FQN is
     * treated as resolved and added to the import list — this lets the AI agent
     * disambiguate types that have the same simple name in different packages
     * (e.g. {@code java.util.List} vs {@code java.awt.List}) without writing
     * the FQN into the source text.
     *
     * <p>Manual FQNs are validated: a FQN that is neither a project type nor a
     * loadable JDK class is reported as unresolved so the AI agent cannot inject
     * a non-existent import that would fail to compile.
     *
     * @param entry         the loaded project entry
     * @param targetClass   the class where the method body will be placed
     * @param bodyText      the new method body text
     * @param manualImports optional fully-qualified names to force-resolve;
     *                      may be empty/null
     * @return resolution result with imports to add and/or unresolved types
     */
    public Result resolve(ProjectEntry entry, CtType<?> targetClass, String bodyText,
                          List<String> manualImports) {
        return resolve(entry, targetClass, bodyText, manualImports, null);
    }

    /**
     * As {@link #resolve(ProjectEntry, CtType, String, List)}, but with an explicit
     * {@code selfSimpleName}: the simple name of the type the text will live in — the
     * target class, or the name of the class being created ({@code add_class}, where
     * {@code targetClass} is null). References to it (constructor calls, static
     * factories, self-references) are not imports (N11).
     */
    public Result resolve(ProjectEntry entry, CtType<?> targetClass, String bodyText,
                          List<String> manualImports, String selfSimpleName) {
        // targetClass may be null when creating a brand-new class (no existing
        // type yet). In that case there is no existing import scope, same-package
        // membership, or self-reference to skip.
        try (ProjectClassLoader loader = ProjectClassLoader.of(entry)) {
            return resolve(entry, targetClass, bodyText, manualImports, loader, selfSimpleName);
        }
    }

    private Result resolve(ProjectEntry entry, CtType<?> targetClass, String bodyText,
                           List<String> manualImports, ProjectClassLoader loader,
                           String selfSimpleName) {
        Set<String> alreadyImported = targetClass != null ? collectImportedTypeNames(targetClass) : new HashSet<>();
        Set<String> projectTypeNames = collectProjectTypeNames(entry);
        Set<String> javaLangTypes = collectJavaLangTypes();
        Set<String> typeParameters = collectTypeParameterNames(targetClass, bodyText);

        // Index manual imports by simple name for fast lookup. Only non-blank
        // FQNs are considered; duplicates collapse silently.
        Map<String, String> manualBySimple = new HashMap<>();
        if (manualImports != null) {
            for (String fqn : manualImports) {
                if (fqn == null || fqn.isBlank()) continue;
                String simple = fqn.substring(fqn.lastIndexOf('.') + 1);
                if (!simple.isEmpty()) manualBySimple.putIfAbsent(simple, fqn);
            }
        }

        // Extract potential type names from body text (capitalized identifiers)
        Set<String> potentialTypes = extractTypeNames(bodyText);
        potentialTypes.removeAll(typeParameters);

        // N11: names declared in the text itself (variables/fields/constants like
        // "int SIZE = 8;") and fields/constants of the target class are member
        // accesses, not type references.
        potentialTypes.removeAll(collectDeclaredVariableNames(bodyText));
        if (targetClass != null) potentialTypes.removeAll(collectFieldNames(targetClass));
        String selfName = selfSimpleName != null && !selfSimpleName.isBlank()
                ? selfSimpleName
                : (targetClass != null ? targetClass.getSimpleName() : null);
        if (selfName != null) potentialTypes.remove(selfName);

        List<String> importsToAdd = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();

        for (String simpleName : potentialTypes) {
            // Skip if already imported or in java.lang or same package
            if (alreadyImported.contains(simpleName)) continue;
            if (isCoveredByOnDemandImport(alreadyImported, entry, simpleName, loader)) continue;
            if (javaLangTypes.contains(simpleName)) continue;
            if (targetClass != null) {
                // Check if type is in same package. Im Default-Package ist der
                // qualifizierte Name der Simple Name selbst.
                String pkg = targetClass.getPackage() != null
                        ? targetClass.getPackage().getQualifiedName() : "";
                String samePackageQualified = (pkg == null || pkg.isEmpty())
                        ? simpleName
                        : pkg + "." + simpleName;
                if (projectTypeNames.contains(samePackageQualified)) continue;
            }
            // Check if it's the target class itself (or the class being created)
            if (selfName != null && selfName.equals(simpleName)) continue;

            // Nested types of the target class (or its enclosing types) are in
            // scope without an import (Java scoping) — skip them.
            if (targetClass != null && isNestedInScope(targetClass, simpleName)) continue;

            // Manual import override: if the agent supplied a FQN whose simple
            // name matches, validate it (project type or loadable JDK class)
            // and treat it as resolved. This disambiguates types like
            // java.util.List vs java.awt.List without forcing the FQN into the
            // source text.
            String manualFqn = manualBySimple.get(simpleName);
            if (manualFqn != null) {
                if (isValidImport(entry, manualFqn, loader)) {
                    importsToAdd.add(manualFqn);
                    continue;
                }
                // Invalid manual FQN — report as unresolved so the agent cannot
                // inject a non-existent import that would break compilation.
                unresolved.add(simpleName + " (manual import '" + manualFqn
                        + "' is not a project type or loadable JDK class)");
                continue;
            }

            // Search project types for a match
            List<String> matches = findInProject(entry, simpleName);
            if (matches.isEmpty()) {
                // Not in project — check if it's a JDK type. Two strategies:
                // 1. Try java.lang.<simpleName> (covers InterruptedException, etc.)
                // 2. Check if a fully-qualified name ending with .<simpleName>
                //    appears in the body text and can be loaded via Class.forName
                //    (covers javax.swing.Timer, java.awt.EventQueue, etc. when
                //    the user writes the FQN directly in the body).
                if (isJavaLangType(simpleName)) continue;
                if (isFullyQualifiedJdkType(bodyText, simpleName, loader)) continue;
                unresolved.add(simpleName);
            } else if (matches.size() == 1) {
                importsToAdd.add(matches.get(0));
            } else {
                // Ambiguous: multiple types with the same simple name in different
                // packages. Report as unresolved with the candidates so the user
                // can pick the fully qualified name.
                unresolved.add(simpleName + " (ambiguous: " + String.join(" | ", matches) + ")");
            }
        }

        // Ausdruecklich angeforderte Imports gelten auch, wenn der Typ im Text nur qualifiziert
        // (oder gar nicht) vorkommt: gueltige werden uebernommen, ungueltige gemeldet.
        for (String fqn : manualBySimple.values()) {
            String simple = fqn.substring(fqn.lastIndexOf('.') + 1);
            if (importsToAdd.contains(fqn) || alreadyImported.contains(simple)) continue;
            if (unresolved.stream().anyMatch(u -> u.startsWith(simple + " ("))) continue;
            if (isValidImport(entry, fqn, loader)) {
                importsToAdd.add(fqn);
            } else {
                unresolved.add(simple + " (manual import '" + fqn
                        + "' is not a project type or loadable JDK class)");
            }
        }

        return new Result(importsToAdd, unresolved);
    }

    /**
     * Returns true if the fully-qualified name is either a project type or a
     * loadable JDK class. Used to validate manual imports so the AI agent cannot
     * inject a non-existent import that would break compilation.
     */
    private boolean isValidImport(ProjectEntry entry, String fqn, ProjectClassLoader loader) {
        // Check project types first, incl. nested types (TypeLookup.find accepts a.Outer.Inner)
        if (entry.model() != null && TypeLookup.find(entry.model(), fqn) != null) {
            return true;
        }
        // Check if it's a loadable JDK class
        return loader.canLoad(fqn);
    }

    /** {@code true} when {@code simpleName} is a nested type of {@code target} or one of its enclosing types. */
    private static boolean isNestedInScope(CtType<?> target, String simpleName) {
        for (CtType<?> t = target; t != null; t = t.getDeclaringType()) {
            if (t.getNestedType(simpleName) != null) return true;
        }
        return false;
    }

    /**
     * Checks whether a simple name is covered by an on-demand import ({@code pkg.*})
     * of the target file (e.g. {@code java.awt.Color} via
     * {@code import java.awt.*;}). Prevents redundant single imports.
     */
    private boolean isCoveredByOnDemandImport(Set<String> imported, ProjectEntry entry, String simpleName,
                                              ProjectClassLoader loader) {
        for (String s : imported) {
            if (s.endsWith(".*")) {
                String pkg = s.substring(0, s.length() - 2);
                if (isValidImport(entry, pkg + "." + simpleName, loader)) return true;
            }
        }
        return false;
    }

    /**
     * Collects the simple names of the import statements actually present
     * in the class file. On-demand imports are recorded as {@code "pkg.*"}.
     *
     * <p>Deliberately NOT {@code getReferencedTypes()}: an FQN usage
     * (e.g. {@code private javax.swing.JLabel[][] cells}) does NOT make the simple
     * name {@code JLabel} available in scope — only a real import
     * does. Treating referenced types as "already imported"
     * broke simple names in new bodies without an import (found in
     * the Battleship dogfooding: the JLabel import was skipped, javac
     * failed with 3 errors).</p>
     */
    private Set<String> collectImportedTypeNames(CtType<?> type) {
        Set<String> names = new HashSet<>();
        if (type == null) return names;
        try {
            var cu = type.getFactory().CompilationUnit().getOrCreate(type);
            for (var imp : cu.getImports()) {
                String s = imp.toString().trim();
                if (s.startsWith("import ")) s = s.substring("import ".length());
                s = s.trim();
                if (s.endsWith(";")) s = s.substring(0, s.length() - 1);
                s = s.trim();
                if (s.startsWith("static ")) s = s.substring("static ".length()).trim();
                if (s.isEmpty()) continue;
                if (s.endsWith(".*")) {
                    names.add(s);
                } else {
                    int dot = s.lastIndexOf('.');
                    names.add(dot >= 0 ? s.substring(dot + 1) : s);
                }
            }
        } catch (Exception e) {
            // Best-effort: bei Fehlern bleibt die Menge leer — lieber ein
            // gelegentlich doppelter Import als ein fehlender.
            LOG.debug("Could not collect declared type names: {}", e.getMessage());
        }
        return names;
    }

    /**
     * Names of type parameters valid in the new text: those of the target class (and its
     * outer classes) as well as those declared in the text itself ({@code <T extends Number> T pick(...)}).
     */
    private Set<String> collectTypeParameterNames(CtType<?> targetClass, String text) {
        Set<String> names = new HashSet<>();
        for (CtType<?> t = targetClass; t != null; t = t.getDeclaringType()) {
            t.getFormalCtTypeParameters().forEach(p -> names.add(p.getSimpleName()));
        }
        String code = blankNonCode(text);
        if (code != null) {
            Matcher m = GENERIC_DECLARATION.matcher(code);
            if (m.find()) {
                for (String part : de.jare.rewisp.rewrite.recipes.RecipeSupport.splitTopLevel(m.group(1))) {
                    Matcher id = Pattern.compile("^[A-Z][A-Za-z0-9_]*").matcher(part);
                    if (id.find()) names.add(id.group());
                }
            }
        }
        return names;
    }

    /** Leading type parameter declaration ({@code [Modifier] <T, U extends X> ...}) at the start of the text. */
    private static final Pattern GENERIC_DECLARATION = Pattern.compile(
            "^\\s*(?:(?:public|private|protected|static|final|abstract|synchronized|default)\\s+)*"
            + "<((?:[^<>]|<[^<>]*>)*)>");

    private Set<String> collectProjectTypeNames(ProjectEntry entry) {
        return TypeLookup.topLevelNames(entry.model());
    }

    private Set<String> collectJavaLangTypes() {
        return Set.of(
            "String", "Integer", "Long", "Double", "Float", "Boolean",
            "Object", "System", "Math", "Thread", "Exception", "RuntimeException",
            "Class", "Comparable", "Number", "Character", "Void", "Override",
            "Deprecated", "SuppressWarnings", "Iterable", "AutoCloseable",
            "StringBuilder", "StringBuffer"
        );
    }

    private Set<String> extractTypeNames(String bodyText) {
        Set<String> names = new HashSet<>();
        // Match capitalized identifiers that look like type names, but only in
        // code regions. String/char literals and comments are blanked out first
        // so that words like "Failed" in throw new Exception("Failed") or
        // "TODO" in a // TODO comment are not mistaken for unresolved types.
        String codeOnly = blankNonCode(bodyText);
        // Blank static constant/field accesses like Color.WHITE, Math.PI,
        // BorderLayout.CENTER so the member name is not mistaken for a type.
        // Only all-caps identifiers after a dot are blanked; mixed-case
        // members like Map.Entry are preserved (Entry could be a type).
        codeOnly = blankStaticAccess(codeOnly);
        Pattern p = Pattern.compile(
            "(?<![\\w.$])([A-Z][a-zA-Z0-9_]*)\\b");
        Matcher m = p.matcher(codeOnly);
        while (m.find()) {
            String name = m.group(1);
            // Skip ALL_CAPS constants like MAX_VALUE, DEFAULT_TIMEOUT.
            // These follow SCREAMING_SNAKE_CASE (uppercase + underscore)
            // and are not type names. Single-word all-caps identifiers like
            // URL or JSON are kept because they could be type names.
            if (name.indexOf('_') >= 0 && name.equals(name.toUpperCase())) continue;
            // Name einer Variablen-/Felddeklaration ("char[] ALL = ...", "int X;") ist kein Typ
            if (isDeclaredVariableName(codeOnly, m.start(1), m.end(1))) continue;
            names.add(name);
        }
        return names;
    }

    /**
     * Names of variables/fields/constants declared in the text itself
     * ({@code int SIZE = 8;}, {@code Foo bar, baz;}): usages of these names elsewhere
     * in the text are member/local accesses, not type references (N11).
     */
    private static Set<String> collectDeclaredVariableNames(String bodyText) {
        Set<String> names = new HashSet<>();
        String codeOnly = blankStaticAccess(blankNonCode(bodyText));
        if (codeOnly == null) return names;
        Matcher m = Pattern.compile("(?<![\\w.$])([A-Za-z_][A-Za-z0-9_]*)\\b").matcher(codeOnly);
        while (m.find()) {
            if (isDeclaredVariableName(codeOnly, m.start(1), m.end(1))) names.add(m.group(1));
        }
        return names;
    }

    /**
     * Simple names of all fields (incl. constants and enum constants) of the target class
     * and its superclasses: using them in a body is a field access, not a type (N11).
     */
    private static Set<String> collectFieldNames(CtType<?> targetClass) {
        Set<String> names = new HashSet<>();
        for (CtType<?> t = targetClass; t != null; ) {
            for (var f : t.getFields()) names.add(f.getSimpleName());
            var supRef = t.getSuperclass();
            CtType<?> sup = supRef == null ? null : supRef.getTypeDeclaration();
            if (sup == null || sup == t) break;
            t = sup;
        }
        return names;
    }

    /**
     * {@code true} when the identifier directly follows a type (identifier, {@code ]}, {@code >} or {@code ,}) and
     * is followed by {@code =} (not {@code ==}), {@code ;} or {@code ,}: then it names a variable.
     */
    private static boolean isDeclaredVariableName(String code, int start, int end) {
        int b = start - 1;
        while (b >= 0 && Character.isWhitespace(code.charAt(b))) b--;
        if (b < 0) return false;
        char before = code.charAt(b);
        if (!(Character.isJavaIdentifierPart(before) || before == ']' || before == '>' || before == ',')) return false;
        int a = end;
        while (a < code.length() && Character.isWhitespace(code.charAt(a))) a++;
        if (a >= code.length()) return false;
        char after = code.charAt(a);
        if (after == ';' || after == ',') return true;
        return after == '=' && (a + 1 >= code.length() || code.charAt(a + 1) != '=');
    }

    /**
     * Returns a copy of {@code text} with static constant/field accesses
     * ({@code .UPPERCASE_IDENTIFIER}) replaced by spaces, preserving length
     * and line structure. This prevents member names like {@code WHITE} in
     * {@code Color.WHITE} from being mistaken for unresolved type names.
     * Only all-caps identifiers after a dot are blanked; mixed-case member
     * accesses like {@code Map.Entry} are preserved.
     */
    private static String blankStaticAccess(String text) {
        if (text == null) return null;
        char[] out = text.toCharArray();
        Pattern p = Pattern.compile(
            "\\.([A-Z][A-Z0-9_]*)\\b");
        Matcher m = p.matcher(text);
        while (m.find()) {
            for (int i = m.start(1); i < m.end(1); i++) {
                out[i] = ' ';
            }
        }
        return new String(out);
    }

    /**
     * Checks whether a simple name corresponds to a {@code java.lang} type
     * by attempting {@code Class.forName("java.lang." + simpleName)}.
     * This catches types not in the hardcoded list, such as
     * {@code InterruptedException}, {@code NullPointerException}, etc.
     */
    private boolean isJavaLangType(String simpleName) {
        try {
            Class.forName("java.lang." + simpleName, false,
                    ClassLoader.getSystemClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /**
     * Checks whether the body text contains a fully-qualified name ending
     * with {@code .simpleName} that can be loaded as a JDK class via
     * {@code Class.forName}. This covers cases where the user writes the
     * fully-qualified name directly in the body, e.g.
     * {@code javax.swing.Timer} or {@code java.awt.EventQueue}.
     *
     * <p>The search is performed on code-only text (string literals and
     * comments blanked out) to avoid false positives.
     *
     * @param bodyText  the raw method body text
     * @param simpleName the simple type name to search for
     * @return {@code true} if a loadable FQN was found
     */
    private boolean isFullyQualifiedJdkType(String bodyText, String simpleName, ProjectClassLoader loader) {
        String codeOnly = blankNonCode(bodyText);
        // Match patterns like "pkg.subpkg.SimpleName" where the package
        // segments start with lowercase. The last segment must exactly match
        // the simple name we are looking for.
        Pattern p = Pattern.compile(
            "\\b([a-z][a-zA-Z0-9_]*(?:\\.[a-z][a-zA-Z0-9_]*)*)\\."
            + Pattern.quote(simpleName) + "\\b");
        Matcher m = p.matcher(codeOnly);
        while (m.find()) {
            String fqn = m.group(1) + "." + simpleName;
            if (loader.canLoad(fqn)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns a copy of {@code text} with string literals, char literals,
     * line comments ({@code //...}), and block comments ({@code /* ... *{@literal /})
     * replaced by spaces, preserving length and line structure so that
     * character offsets and word boundaries are unaffected. Used to scan only
     * real code for type-name candidates.
     */
    private static String blankNonCode(String text) {
        if (text == null) return null;
        char[] out = text.toCharArray();
        int i = 0, n = out.length;
        while (i < n) {
            char c = out[i];
            // Line comment
            if (c == '/' && i + 1 < n && out[i + 1] == '/') {
                while (i < n && out[i] != '\n') { out[i] = ' '; i++; }
                continue;
            }
            // Block comment
            if (c == '/' && i + 1 < n && out[i + 1] == '*') {
                out[i] = ' '; out[i + 1] = ' '; i += 2;
                while (i < n) {
                    if (out[i] == '*' && i + 1 < n && out[i + 1] == '/') {
                        out[i] = ' '; out[i + 1] = ' '; i += 2;
                        break;
                    }
                    if (out[i] != '\n') out[i] = ' ';
                    i++;
                }
                continue;
            }
            // Text block ("""...""")
            if (c == '"' && i + 2 < n && out[i + 1] == '"' && out[i + 2] == '"') {
                out[i] = ' '; out[i + 1] = ' '; out[i + 2] = ' '; i += 3;
                while (i < n) {
                    if (out[i] == '\\' && i + 1 < n) { out[i] = ' '; if (out[i + 1] != '\n') out[i + 1] = ' '; i += 2; continue; }
                    if (out[i] == '"' && i + 2 < n && out[i + 1] == '"' && out[i + 2] == '"') {
                        out[i] = ' '; out[i + 1] = ' '; out[i + 2] = ' '; i += 3;
                        break;
                    }
                    if (out[i] != '\n') out[i] = ' ';
                    i++;
                }
                continue;
            }
            // String literal
            if (c == '"') {
                out[i] = ' '; i++;
                while (i < n) {
                    char sc = out[i];
                    if (sc == '\\' && i + 1 < n) { out[i] = ' '; out[i + 1] = ' '; i += 2; continue; }
                    if (sc == '"') { out[i] = ' '; i++; break; }
                    if (sc != '\n') out[i] = ' ';
                    i++;
                }
                continue;
            }
            // Char literal
            if (c == '\'') {
                out[i] = ' '; i++;
                while (i < n) {
                    char cc = out[i];
                    if (cc == '\\' && i + 1 < n) { out[i] = ' '; out[i + 1] = ' '; i += 2; continue; }
                    if (cc == '\'') { out[i] = ' '; i++; break; }
                    if (cc != '\n') out[i] = ' ';
                    i++;
                }
                continue;
            }
            i++;
        }
        return new String(out);
    }

    private static final String[] COMMON_JDK_PACKAGES = {
        "java.util", "java.util.function", "java.util.concurrent", "java.util.stream", "java.io",
        "java.nio.file", "java.time", "java.math", "java.net", "java.text"};

    /**
     * Hint text for unresolved types: names the {@code imports} parameter and suggests matching fully
     * qualified names for JDK types from common packages (e.g. {@code List} -> {@code java.util.List}).
     * Ambiguous or unknown names only get the general hint; nothing is ever guessed or imported.
     */
    public static String importHint(Collection<String> unresolvedSimpleNames) {
        List<String> suggestions = new ArrayList<>();
        for (String simple : unresolvedSimpleNames) {
            if (simple == null || simple.isBlank() || simple.indexOf('.') >= 0) continue;
            for (String pkg : COMMON_JDK_PACKAGES) {
                try {
                    Class.forName(pkg + "." + simple, false, ClassLoader.getPlatformClassLoader());
                    suggestions.add("\"" + pkg + "." + simple + "\"");
                } catch (ClassNotFoundException | LinkageError ignored) {
                    // kein Treffer in diesem Paket
                }
            }
        }
        String hint = "Pass the import via the 'imports' parameter";
        if (!suggestions.isEmpty()) hint += " (e.g. imports=[" + String.join(", ", suggestions) + "])";
        return hint + " or use the fully qualified name.";
    }

    private List<String> findInProject(ProjectEntry entry, String simpleName) {
        // All named types, incl. nested ones (importable as a.Outer.Inner)
        return new ArrayList<>(TypeLookup.allNamesBySimpleName(entry.model(), simpleName));
    }
}
