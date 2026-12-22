/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.lite;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import de.jare.javaparser.lite.FieldDecl;
import de.jare.javaparser.lite.ImportDecl;
import de.jare.javaparser.lite.JavaLiteParserService;
import de.jare.javaparser.lite.JavaLitePrinter;
import de.jare.javaparser.lite.LiteCompilationUnit;
import de.jare.javaparser.lite.TypeDecl;
import de.jare.rewisp.api.RewispException;
import de.jare.rewisp.model.ErrorType;

/**
 * Adapter between rewisp and the REWRITE-Lite parse model ({@code de.jare.javaparser.lite}, jc artifact).
 * Spoon stays responsible for load/read/pre-analysis; this class only performs the structural edit
 * on the lite model and prints the result deterministically.
 *
 * @author Janusch Rentenatus
 */
public final class LiteEditSupport {

    private LiteEditSupport() {
    }

    /** All parse errors of the unit (unit level + type level, recursive) as human-readable messages. */
    public static List<String> collectErrors(LiteCompilationUnit unit) {
        List<String> out = new ArrayList<>();
        for (de.jare.javaparser.lite.ErrorNode e : unit.getErrors()) {
            out.add("offset " + e.getOffset() + ": " + e.getMessage());
        }
        collectTypeErrors(unit.getTypes(), out);
        return out;
    }

    private static void collectTypeErrors(List<TypeDecl> types, List<String> out) {
        for (TypeDecl t : types) {
            for (de.jare.javaparser.lite.ErrorNode e : t.getErrors()) {
                out.add(t.getName() + ": " + e.getMessage());
            }
            collectTypeErrors(t.getNestedTypes(), out);
        }
    }

    /** Parses one source file into the lite model (never throws on syntax errors — they become ERROR nodes). */
    public static LiteCompilationUnit parse(Path file) throws IOException {
        String source = de.jare.rewisp.util.SourceFiles.readText(file);
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        unit.setSourceFile(file.toString());
        return unit;
    }

    /** Finds a type by simple name, nested name ({@code Outer.Inner} / {@code Outer$Inner}) or FQN. */
    public static TypeDecl findType(LiteCompilationUnit unit, String className) {
        TypeHit hit = findHit(unit, className);
        return hit == null ? null : hit.decl;
    }

    /** Nesting depth of a type (top-level = 1), 0 when not found. */
    public static int depthOf(LiteCompilationUnit unit, String className) {
        TypeHit hit = findHit(unit, className);
        return hit == null ? 0 : hit.depth;
    }

    private record TypeHit(TypeDecl decl, int depth) { }

    private static TypeHit findHit(LiteCompilationUnit unit, String className) {
        String pkg = unit.getPackageName() == null ? "" : unit.getPackageName();
        return findHit(unit.getTypes(), className, pkg, 1);
    }

    private static TypeHit findHit(List<TypeDecl> types, String className, String prefix, int depth) {
        for (TypeDecl t : types) {
            String fqn = prefix.isEmpty() ? t.getName() : prefix + "." + t.getName();
            if (className.equals(t.getName()) || className.equals(fqn)
                    || className.equals(prefix.isEmpty() ? t.getName() : prefix + "$" + t.getName())) {
                return new TypeHit(t, depth);
            }
            TypeHit anon = findAnonHit(t, className, fqn, depth);
            if (anon != null) {
                return anon;
            }
            TypeHit nested = findHit(t.getNestedTypes(), className, fqn, depth + 1);
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    /**
     * Anonymous classes ({@code new X() { ... }}) attached to field initializers or enum constants
     * are their own {@link TypeDecl} (kind ANONYMOUS) hanging off the {@link FieldDecl}. They are
     * addressable like javac names them: {@code Owner$1}, {@code Owner$2}, ... — numbered per owner
     * type in declaration order. Only field-level anonymous classes are visible to the lite model;
     * ones created inside method bodies stay opaque initializer blobs.
     */
    private static TypeHit findAnonHit(TypeDecl owner, String className, String ownerFqn, int depth) {
        int n = 0;
        for (FieldDecl f : owner.getFields()) {
            TypeDecl anon = f.getAnonymousClass();
            if (anon == null) continue;
            n++;
            String anonFqn = ownerFqn + "$" + n;
            if (className.equals(owner.getName() + "$" + n) || className.equals(anonFqn)
                    || className.equals(anonFqn.replace('.', '$'))) {
                return new TypeHit(anon, depth + 1);
            }
            TypeHit nested = findHit(anon.getNestedTypes(), className, anonFqn, depth + 2);
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    /**
     * Adds a field to the target class on the lite model and returns the printed file content.
     *
     * @param index optional 0-based member position; {@code null} = append at the end
     * @param importsToAdd FQNs to add to the import list (from the Spoon pre-analysis)
     */
    public static String addField(Path file, String className, String fieldName, String type,
                                  String modifiers, String initializer, Integer index,
                                  List<String> importsToAdd) throws IOException {
        return addField(de.jare.rewisp.util.SourceFiles.readText(file), className, fieldName, type,
                modifiers, initializer, index, importsToAdd);
    }

    /** String-based variant of { #addField(Path, String, String, String, String, String, Integer, List)}. */
    public static String addField(String source, String className, String fieldName, String type,
                                  String modifiers, String initializer, Integer index,
                                  List<String> importsToAdd) {
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        TypeDecl t = findType(unit, className);
        if (t == null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND,
                    "Class not found in lite model: " + className, Map.of("className", className));
        }
        for (FieldDecl f : t.getFields()) {
            if (f.getName().equals(fieldName)) {
                throw new RewispException(ErrorType.FIELD_EXISTS,
                        "Field '" + fieldName + "' already exists in class " + t.getName(),
                        Map.of("className", className, "fieldName", fieldName));
            }
        }
        FieldDecl fd = new FieldDecl();
        fd.setType(type);
        fd.setName(fieldName);
        if (modifiers != null && !modifiers.isBlank()) {
            fd.setModifiers(Arrays.asList(modifiers.trim().split("[\\s,]+")));
        }
        if (initializer != null && !initializer.isBlank()) {
            fd.setInitializerRaw(initializer);
        }
        List<FieldDecl> fields = new ArrayList<>(t.getFields());
        int at = index != null ? Math.max(0, Math.min(index, fields.size())) : fields.size();
        fields.add(at, fd);
        t.setFields(fields);
        if (importsToAdd != null && !importsToAdd.isEmpty()) {
            List<ImportDecl> imports = new ArrayList<>(unit.getImports());
            for (String imp : importsToAdd) {
                boolean present = imports.stream().anyMatch(i -> i.getName().equals(imp));
                if (!present) {
                    ImportDecl id = new ImportDecl();
                    id.setName(imp);
                    imports.add(id);
                }
            }
            unit.setImports(imports);
        }
        return JavaLitePrinter.print(unit);
    }

    /**
     * Removes a method or field declaration from the target class on the lite model and returns
     * the printed file content. Leading comments (Javadoc) of the removed member are transferred
     * to the next remaining member, so a remove+add sequence does not lose documentation.
     */
    public static String removeMember(Path file, String className, String memberName,
                                      String scope, String signature) throws IOException {
        return removeMember(de.jare.rewisp.util.SourceFiles.readText(file), className, memberName, scope, signature);
    }

    /** String-based variant of {@link #removeMember(Path, String, String, String, String)}. */
    public static String removeMember(String source, String className, String memberName,
                                      String scope, String signature) {
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        TypeDecl t = findType(unit, className);
        if (t == null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND,
                    "Class not found in lite model: " + className, Map.of("className", className));
        }
        if ("field".equals(scope)) {
            List<FieldDecl> fields = new ArrayList<>(t.getFields());
            int idx = -1;
            for (int i = 0; i < fields.size(); i++) {
                if (fields.get(i).getName().equals(memberName)) { idx = i; break; }
            }
            if (idx < 0) {
                throw new RewispException(ErrorType.MEMBER_NOT_FOUND,
                        "Field '" + memberName + "' not found in " + t.getName(),
                        Map.of("className", className, "memberName", memberName, "scope", scope));
            }
            FieldDecl removed = fields.remove(idx);
            transferComments(removed.getLeadingComments(), fields, t);
            t.setFields(fields);
        } else {
            List<de.jare.javaparser.lite.MethodDecl> methods = new ArrayList<>(t.getMethods());
            List<String> sigParams = signature == null || signature.isBlank()
                    ? List.of() : de.jare.rewisp.edit.SourceCodeUtils.splitTopLevelCommas(signature);
            int idx = -1;
            for (int i = 0; i < methods.size(); i++) {
                de.jare.javaparser.lite.MethodDecl m = methods.get(i);
                if (!m.getName().equals(memberName) && !(m.isConstructor() && "<init>".equals(memberName))) continue;
                if (!sigParams.isEmpty() && !signatureMatches(m, sigParams)) continue;
                idx = i;
                break;
            }
            if (idx < 0) {
                throw new RewispException(ErrorType.MEMBER_NOT_FOUND,
                        "Method '" + memberName + "' not found in " + t.getName(),
                        Map.of("className", className, "memberName", memberName, "scope", scope));
            }
            de.jare.javaparser.lite.MethodDecl removed = methods.remove(idx);
            transferComments(removed.getLeadingComments(), t.getFields(), t);
            t.setMethods(methods);
        }
        return JavaLitePrinter.print(unit);
    }

    /** Prepends the removed member's comments to the next remaining member (field list first). */
    private static void transferComments(List<String> comments, List<FieldDecl> fields, TypeDecl t) {
        if (comments == null || comments.isEmpty()) return;
        if (!fields.isEmpty()) {
            FieldDecl next = fields.get(0);
            List<String> merged = new ArrayList<>(comments);
            if (next.getLeadingComments() != null) merged.addAll(next.getLeadingComments());
            next.setLeadingComments(merged);
        } else if (!t.getMethods().isEmpty()) {
            de.jare.javaparser.lite.MethodDecl next = t.getMethods().get(0);
            List<String> merged = new ArrayList<>(comments);
            if (next.getLeadingComments() != null) merged.addAll(next.getLeadingComments());
            next.setLeadingComments(merged);
        }
    }

    /** Erasure-reduced comparison of method params against the given signature. */
    private static boolean signatureMatches(de.jare.javaparser.lite.MethodDecl m, List<String> sigParams) {
        List<de.jare.javaparser.lite.ParamDecl> params = m.getParams();
        if (params.size() != sigParams.size()) return false;
        for (int i = 0; i < params.size(); i++) {
            if (!eraseType(params.get(i).getType()).equals(eraseType(sigParams.get(i)))) return false;
        }
        return true;
    }

    private static String eraseType(String type) {
        if (type == null) return "";
        String t = type.trim();
        int lt = t.indexOf('<');
        if (lt >= 0) t = t.substring(0, lt);
        int dot = t.lastIndexOf('.');
        if (dot >= 0) t = t.substring(dot + 1);
        return t;
    }

    /**
     * Renames a declaration (type, method overloads, or field) in the target class on the lite model
     * and returns the printed file content. For scope "class" the type name and its constructors are
     * renamed (the source file move is handled by the caller).
     */
    public static String renameMember(Path file, String className, String oldName, String newName,
                                      String scope) throws IOException {
        return renameMember(de.jare.rewisp.util.SourceFiles.readText(file), className, oldName, newName, scope);
    }

    /** String-based variant of {@link #renameMember(Path, String, String, String, String)}. */
    public static String renameMember(String source, String className, String oldName, String newName,
                                      String scope) {
        // Byte-exakter Splice (kein Reprint): das Lite-Modell liefert nur die Anker-Offsets der
        // Deklarationen, ersetzt wird der Bezeichner im maskierten Rohtext.
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        TypeDecl t = findType(unit, className);
        if (t == null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND,
                    "Class not found in lite model: " + className, Map.of("className", className));
        }
        String masked = maskLiteralsAndComments(source);
        java.util.regex.Pattern p = java.util.regex.Pattern
                .compile("\\b" + java.util.regex.Pattern.quote(oldName) + "\\b");
        List<int[]> hits = new ArrayList<>();
        if ("class".equals(scope)) {
            hits.add(anchorHit(masked, p, t.getStartOffset(), t.getBodyStart() > 0 ? t.getBodyStart() : source.length()));
            for (de.jare.javaparser.lite.MethodDecl m : t.getMethods()) {
                if (m.isConstructor() && oldName.equals(m.getName())) {
                    hits.add(anchorHit(masked, p, m.getSignatureStart(),
                            m.getBodyStart() > 0 ? m.getBodyStart() : source.length()));
                }
            }
        } else if ("field".equals(scope)) {
            boolean found = false;
            for (FieldDecl f : t.getFields()) {
                if (f.getName().equals(oldName)) {
                    hits.add(anchorHit(masked, p, f.getOffset(), source.length()));
                    found = true;
                }
            }
            if (!found) {
                throw new RewispException(ErrorType.MEMBER_NOT_FOUND,
                        "Field '" + oldName + "' not found in " + t.getName(),
                        Map.of("className", className, "memberName", oldName, "scope", scope));
            }
        } else {
            boolean found = false;
            for (de.jare.javaparser.lite.MethodDecl m : t.getMethods()) {
                if (m.getName().equals(oldName) || (m.isConstructor() && "<init>".equals(oldName))) {
                    hits.add(anchorHit(masked, p, m.getSignatureStart(),
                            m.getBodyStart() > 0 ? m.getBodyStart() : source.length()));
                    found = true;
                }
            }
            if (!found) {
                throw new RewispException(ErrorType.MEMBER_NOT_FOUND,
                        "Method '" + oldName + "' not found in " + t.getName(),
                        Map.of("className", className, "memberName", oldName, "scope", scope));
            }
        }
        StringBuilder sb = new StringBuilder(source);
        for (int i = hits.size() - 1; i >= 0; i--) {
            int[] h = hits.get(i);
            if (h != null) sb.replace(h[0], h[1], newName);
        }
        return sb.toString();
    }

    /** First whole-word occurrence of the pattern at/after the anchor (bounded by end); null if none. */
    private static int[] anchorHit(String masked, java.util.regex.Pattern p, int anchor, int end) {
        if (anchor < 0) return null;
        java.util.regex.Matcher m = p.matcher(masked);
        m.region(Math.min(masked.length(), anchor), Math.min(masked.length(), Math.max(end, anchor)));
        return m.find() ? new int[] { m.start(), m.end() } : null;
    }

    /**
     * Adds a method (or constructor when {@code methodName} equals the class name) to the target
     * class on the lite model and returns the printed file content. {@code parameters} is a
     * comma-separated list like {@code "int count, String label"}; {@code body} is the block body
     * without enclosing braces ({@code null}/blank with an abstract/no-body method prints {@code ;}).
     *
     * @param importsToAdd FQNs to add to the import list (from the Spoon pre-analysis)
     */
    public static String addMethod(Path file, String className, String methodName, String returnType,
                                   String parameters, String modifiers, String body,
                                   List<String> importsToAdd) throws IOException {
        return addMethod(de.jare.rewisp.util.SourceFiles.readText(file), className, methodName, returnType,
                parameters, modifiers, body, importsToAdd);
    }

    /** String-based variant of { #addMethod(Path, String, String, String, String, String, String, List)}. */
    public static String addMethod(String source, String className, String methodName, String returnType,
                                   String parameters, String modifiers, String body,
                                   List<String> importsToAdd) {
        return addMethod(source, className, methodName, returnType, parameters, modifiers, body,
                importsToAdd, List.of());
    }

    /**
     * String-based variant of {@link #addMethod(String, String, String, String, String, String, String, List)}
     * with additional annotations for the new method (e.g. {@code Override} when the signature
     * overrides a supertype method — N119).
     */
    public static String addMethod(String source, String className, String methodName, String returnType,
                                   String parameters, String modifiers, String body,
                                   List<String> importsToAdd, List<String> annotations) {
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        TypeHit hit = findHit(unit, className);
        if (hit == null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND,
                    "Class not found in lite model: " + className, Map.of("className", className));
        }
        TypeDecl t = hit.decl();
        boolean ctor = methodName.equals(t.getName());

        // Param-Liste parsen
        List<de.jare.javaparser.lite.ParamDecl> params = parseParams(parameters, className, methodName);

        // Duplikat-Pruefung (Name + Erasure der Param-Typen)
        for (de.jare.javaparser.lite.MethodDecl existing : t.getMethods()) {
            if (!existing.getName().equals(methodName)) continue;
            if (signatureMatches(existing, params.stream().map(de.jare.javaparser.lite.ParamDecl::getType)
                    .map(LiteEditSupport::eraseType).toList())) {
                throw new RewispException(ErrorType.ERASURE_COLLISION,
                        "Method '" + methodName + "' with the same erased signature already exists in "
                                + t.getName(),
                        Map.of("className", className, "methodName", methodName));
            }
        }

        boolean isInterface = t.getKind() == de.jare.javaparser.lite.TypeKind.INTERFACE
                || t.getKind() == de.jare.javaparser.lite.TypeKind.ANNOTATION_TYPE;
        List<String> mods = new ArrayList<>();
        if (modifiers != null && !modifiers.isBlank()) {
            mods.addAll(Arrays.asList(modifiers.trim().split("[\\s,]+")));
        }
        boolean hasBody = body != null && !body.isBlank();
        // Interface-Methode mit Body braucht 'default' (sonst compile error)
        if (hasBody && isInterface && !mods.contains("default") && !mods.contains("abstract")
                && !mods.contains("static") && !mods.contains("private")) {
            mods.add(0, "default");
        }

        de.jare.javaparser.lite.MethodDecl md = new de.jare.javaparser.lite.MethodDecl();
        md.setName(methodName);
        md.setConstructor(ctor);
        if (!ctor) {
            md.setReturnType(returnType == null || returnType.isBlank() ? "void" : returnType.trim());
        }
        md.setParams(params);
        md.setModifiers(mods);
        if (annotations != null && !annotations.isEmpty()) {
            List<String> anns = new ArrayList<>(annotations);
            anns.removeIf(a -> a == null || a.isBlank());
            if (!anns.isEmpty()) md.setAnnotations(anns);
        }
        String methodIndent = "    ".repeat(hit.depth());
        if (hasBody) {
            String innerIndent = methodIndent + "    ";
            StringBuilder raw = new StringBuilder("\n");
            for (String line : body.split("\r?\n", -1)) {
                raw.append(line.isBlank() ? "\n" : innerIndent + line + "\n");
            }
            raw.append(methodIndent);
            md.setBodyRaw(raw.toString());
            md.setBodyStart(0); // >= 0: Drucker gibt " {" + bodyRaw + "}" aus
            md.setBodyEnd(0);
        } else if (!isInterface && !mods.contains("abstract")) {
            // konkrete Klasse ohne Body: Body {} erzeugen (statt ';' — sonst compile error);
            // bei non-void-Rueckgabe als Stub mit throw (OR-Verhalten)
            String ret = md.getReturnType();
            if (ret != null && !ret.equals("void")) {
                body = "throw new UnsupportedOperationException(\"not implemented\");";
                hasBody = true;
                String innerIndent = methodIndent + "    ";
                md.setBodyRaw("\n" + innerIndent + body + "\n" + methodIndent);
            } else {
                md.setBodyRaw("\n" + methodIndent);
            }
            md.setBodyStart(0);
            md.setBodyEnd(0);
        }
        List<de.jare.javaparser.lite.MethodDecl> methods = new ArrayList<>(t.getMethods());
        methods.add(md);
        t.setMethods(methods);

        if (importsToAdd != null && !importsToAdd.isEmpty()) {
            List<ImportDecl> imports = new ArrayList<>(unit.getImports());
            for (String imp : importsToAdd) {
                boolean present = imports.stream().anyMatch(i -> i.getName().equals(imp));
                if (!present) {
                    ImportDecl id = new ImportDecl();
                    id.setName(imp);
                    imports.add(id);
                }
            }
            unit.setImports(imports);
        }
        return JavaLitePrinter.print(unit);
    }

    /**
     * Adds, edits or removes an annotation on a class, method or field of the target type on the
     * lite model and returns the printed file content.
     *
     * @param mode       "add", "edit" or "remove"
     * @param annotation annotation name (simple or qualified, without '@')
     * @param attributes raw attribute text for add/edit, e.g. {@code value="x", since="1.0"}
     *                   (blank = no parentheses)
     */
    public static String editAnnotation(Path file, String className, String targetType, String targetName,
                                        String mode, String annotation, String attributes) throws IOException {
        return editAnnotation(file, className, targetType, targetName, mode, annotation, attributes, null);
    }

    /** Path variant with imports to insert (e.g. qualified annotation names). */
    public static String editAnnotation(Path file, String className, String targetType, String targetName,
                                        String mode, String annotation, String attributes,
                                        List<String> importsToAdd) throws IOException {
        return editAnnotation(de.jare.rewisp.util.SourceFiles.readText(file), className, targetType, targetName,
                mode, annotation, attributes, importsToAdd);
    }

    /** String-based variant. */
    public static String editAnnotation(String source, String className, String targetType, String targetName,
                                        String mode, String annotation, String attributes,
                                        List<String> importsToAdd) {
        String result = editAnnotationSplice(source, className, targetType, targetName, mode, annotation, attributes);
        return de.jare.rewisp.edit.SourceCodeUtils.insertImports(result, importsToAdd);
    }

    /** The splice itself (no import insertion). */
    private static String editAnnotationSplice(String source, String className, String targetType, String targetName,
                                        String mode, String annotation, String attributes) {
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        TypeDecl t = findType(unit, className);
        if (t == null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND,
                    "Class not found in lite model: " + className, Map.of("className", className));
        }
        // Ziel im Lite-Modell lokalisieren (Validierung + Anker-Offset fuer den Text-Splice)
        List<String> annotations;
        int anchor;
        switch (targetType == null ? "" : targetType) {
            case "class" -> {
                annotations = t.getAnnotations();
                anchor = t.getStartOffset();
            }
            case "method" -> {
                de.jare.javaparser.lite.MethodDecl m = null;
                for (de.jare.javaparser.lite.MethodDecl cand : t.getMethods()) {
                    if (cand.getName().equals(targetName)) { m = cand; break; }
                }
                if (m == null) {
                    throw new RewispException(ErrorType.TARGET_NOT_FOUND,
                            "Method '" + targetName + "' not found in " + t.getName(),
                            Map.of("className", className, "targetName", String.valueOf(targetName)));
                }
                annotations = m.getAnnotations();
                anchor = m.getSignatureStart() >= 0 ? m.getSignatureStart() : t.getBodyStart();
            }
            case "field" -> {
                FieldDecl f = null;
                for (FieldDecl cand : t.getFields()) {
                    if (cand.getName().equals(targetName)) { f = cand; break; }
                }
                if (f == null) {
                    throw new RewispException(ErrorType.TARGET_NOT_FOUND,
                            "Field '" + targetName + "' not found in " + t.getName(),
                            Map.of("className", className, "targetName", String.valueOf(targetName)));
                }
                annotations = f.getAnnotations();
                anchor = f.getOffset() >= 0 ? f.getOffset() : t.getBodyStart();
            }
            default -> throw new RewispException(ErrorType.INVALID_TARGET_TYPE,
                    "targetType must be 'class', 'method', or 'field'",
                    Map.of("targetType", String.valueOf(targetType), "validTypes", "class, method, field"));
        }
        String ann = "@" + annotation
                + (attributes == null || attributes.isBlank() ? "" : "(" + attributes.trim() + ")");
        int idx = indexOfAnnotation(annotations, annotation);
        String masked = maskLiteralsAndComments(source);
        switch (mode) {
            case "add" -> {
                if (idx >= 0) {
                    throw new RewispException(ErrorType.DUPLICATE_ANNOTATION,
                            "Target already has annotation @" + annotation + ".",
                            Map.of("className", className, "targetType", targetType,
                                    "annotation", annotation));
                }
                // byte-exakter Splice: Annotation in eigener Zeile vor der Deklaration einfuegen
                int ls = source.lastIndexOf('\n', Math.max(0, anchor - 1)) + 1;
                int p = ls;
                while (p < anchor && (source.charAt(p) == ' ' || source.charAt(p) == '\t')) p++;
                String indent = source.substring(ls, p);
                return source.substring(0, ls) + indent + ann + "\n" + source.substring(ls);
            }
            case "edit", "remove" -> {
                if (idx < 0) {
                    throw new RewispException(ErrorType.ANNOTATION_NOT_FOUND,
                            "Annotation '@" + annotation + "' not found.",
                            Map.of("className", className, "targetType", targetType,
                                    "annotation", annotation));
                }
                // Annotation als Text im Fenster vor dem Anker finden (maskiert, daher nie in Strings/Kommentaren)
                java.util.regex.Pattern ap = java.util.regex.Pattern.compile(
                        "@" + java.util.regex.Pattern.quote(annotation) + "(?:\\([^()]*\\))?"
                                + "|@" + java.util.regex.Pattern.quote(simpleName(annotation))
                                + "(?:\\([^()]*\\))?");
                java.util.regex.Matcher am = ap.matcher(masked);
                int foundStart = -1, foundEnd = -1, bestDist = Integer.MAX_VALUE;
                while (am.find()) {
                    int dist = Math.abs(am.start() - anchor);
                    if (dist < bestDist) {
                        bestDist = dist;
                        foundStart = am.start();
                        foundEnd = am.end();
                    }
                }
                if (foundStart < 0) {
                    throw new RewispException(ErrorType.ANNOTATION_NOT_FOUND,
                            "Annotation '@" + annotation + "' not found in source text.",
                            Map.of("className", className, "targetType", targetType,
                                    "annotation", annotation));
                }
                if ("edit".equals(mode)) {
                    return source.substring(0, foundStart) + ann + source.substring(foundEnd);
                }
                // remove: steht die Annotation allein auf ihrer Zeile, die ganze Zeile entfernen
                int ls = source.lastIndexOf('\n', foundStart - 1) + 1;
                int le = source.indexOf('\n', foundEnd);
                if (le < 0) le = source.length(); else le++;
                String line = source.substring(ls, le);
                if (line.strip().equals(source.substring(foundStart, foundEnd).strip())) {
                    return source.substring(0, ls) + source.substring(le);
                }
                // inline: Annotation + ein Leerzeichendahinter entfernen
                int end = foundEnd;
                if (end < source.length() && source.charAt(end) == ' ') end++;
                return source.substring(0, foundStart) + source.substring(end);
            }
            default -> throw new RewispException(ErrorType.INVALID_PARAMS,
                    "mode must be 'add', 'edit' or 'remove'", Map.of("mode", mode));
        }
    }

    /** Index of the annotation whose simple name matches (raw text like {@code @Foo("x")}), -1 if absent. */
    private static int indexOfAnnotation(List<String> annotations, String annotation) {
        String search = simpleName(annotation);
        for (int i = 0; i < annotations.size(); i++) {
            if (simpleName(annotations.get(i)).equals(search)) return i;
        }
        return -1;
    }

    /** Simple name of a raw annotation string or plain name: {@code @a.b.Foo("x")} → {@code Foo}. */
    private static String simpleName(String raw) {
        String s = raw.trim();
        if (s.startsWith("@")) s = s.substring(1);
        int paren = s.indexOf('(');
        if (paren >= 0) s = s.substring(0, paren);
        int dot = s.lastIndexOf('.');
        return dot >= 0 ? s.substring(dot + 1) : s;
    }

    /** Parses a comma-separated parameter list like {@code "int count, String label"} into ParamDecls. */
    private static List<de.jare.javaparser.lite.ParamDecl> parseParams(String parameters, String className,
                                                                       String methodName) {
        List<de.jare.javaparser.lite.ParamDecl> params = new ArrayList<>();
        if (parameters == null || parameters.isBlank()) return params;
        for (String p : de.jare.rewisp.edit.SourceCodeUtils.splitTopLevelCommas(parameters)) {
            String frag = p.trim();
            int sp = frag.lastIndexOf(' ');
            if (sp < 0) {
                throw new RewispException(ErrorType.INVALID_PARAMS,
                        "Invalid parameter (expected 'Type name'): '" + frag + "'",
                        Map.of("className", className, "methodName", methodName, "parameter", frag));
            }
            de.jare.javaparser.lite.ParamDecl pd = new de.jare.javaparser.lite.ParamDecl();
            pd.setType(frag.substring(0, sp).trim());
            pd.setName(frag.substring(sp + 1).trim());
            params.add(pd);
        }
        return params;
    }

    /**
     * Rewrites return type and/or parameters of a method on the lite model and returns the printed
     * file content. {@code null} return type / parameters leave that part unchanged.
     */
    public static String rewriteSignature(Path file, String className, String methodName,
                                          String newReturnType, String newParameters,
                                          List<String> importsToAdd) throws IOException {
        return rewriteSignature(de.jare.rewisp.util.SourceFiles.readText(file), className, methodName,
                newReturnType, newParameters, importsToAdd);
    }

    /** String-based variant of {@link #rewriteSignature(Path, String, String, String, String, List)}. */
    public static String rewriteSignature(String source, String className, String methodName,
                                          String newReturnType, String newParameters,
                                          List<String> importsToAdd) {
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        TypeDecl t = findType(unit, className);
        if (t == null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND,
                    "Class not found in lite model: " + className, Map.of("className", className));
        }
        de.jare.javaparser.lite.MethodDecl m = null;
        for (de.jare.javaparser.lite.MethodDecl cand : t.getMethods()) {
            if (cand.getName().equals(methodName)) { m = cand; break; }
        }
        if (m == null) {
            throw new RewispException(ErrorType.METHOD_NOT_FOUND,
                    "Method '" + methodName + "' not found in " + t.getName(),
                    Map.of("className", className, "methodName", methodName));
        }
        if (newReturnType != null && !newReturnType.isBlank() && !m.isConstructor()) {
            m.setReturnType(newReturnType.trim());
        }
        if (newParameters != null) {
            m.setParams(parseParams(newParameters, className, methodName));
        }
        if (importsToAdd != null && !importsToAdd.isEmpty()) {
            List<ImportDecl> imports = new ArrayList<>(unit.getImports());
            for (String imp : importsToAdd) {
                if (imports.stream().noneMatch(i -> i.getName().equals(imp))) {
                    ImportDecl id = new ImportDecl();
                    id.setName(imp);
                    imports.add(id);
                }
            }
            unit.setImports(imports);
        }
        return JavaLitePrinter.print(unit);
    }

    /**
     * Inserts a {@code // TODO: signature of <method> changed - review arguments} comment line
     * (with the line's indentation) before every line that contains one of the given call sites.
     * Text splice on the raw source — comments/strings are irrelevant here because the sites come
     * from the typed Spoon reference search.
     */
    public static String markCallers(String source, String methodName, List<RefSite> sites) {
        if (sites == null || sites.isEmpty()) return source;
        List<Integer> lineStarts = new ArrayList<>();
        lineStarts.add(0);
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == '\n') lineStarts.add(i + 1);
        }
        java.util.TreeSet<Integer> lines = new java.util.TreeSet<>();
        for (RefSite s : sites) {
            if (s.line() >= 1 && s.line() <= lineStarts.size()) lines.add(s.line());
        }
        StringBuilder sb = new StringBuilder(source);
        for (int line : lines.descendingSet()) {
            int ls = lineStarts.get(line - 1);
            int i = ls;
            while (i < source.length() && (source.charAt(i) == ' ' || source.charAt(i) == '\t')) i++;
            String indent = source.substring(ls, i);
            sb.insert(ls, indent + "// TODO: signature of " + methodName + " changed - review arguments\n");
        }
        return sb.toString();
    }

    /**
     * Replaces the body of a method as an offset splice on the lite model's body extent
     * ({@code bodyStart}/{@code bodyEnd}) — the rest of the file stays byte-exact (unlike a full
     * lite reprint). {@code newBody} is the block body without enclosing braces. Imports are
     * inserted textually afterwards.
     */
    public static String replaceMethodBody(Path file, String className, String methodName, String signature,
                                           String newBody, List<String> importsToAdd) throws IOException {
        return replaceMethodBody(de.jare.rewisp.util.SourceFiles.readText(file), className, methodName, signature,
                newBody, importsToAdd);
    }

    /** String-based variant of {@link #replaceMethodBody(Path, String, String, String, String, List)}. */
    public static String replaceMethodBody(String source, String className, String methodName, String signature,
                                           String newBody, List<String> importsToAdd) {
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        TypeDecl t = findType(unit, className);
        if (t == null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND,
                    "Class not found in lite model: " + className, Map.of("className", className));
        }
        List<String> sigParams = signature == null || signature.isBlank()
                ? List.of() : de.jare.rewisp.edit.SourceCodeUtils.splitTopLevelCommas(signature);
        // N116: methodName == simple class name or "<init>" addresses the constructor
        boolean ctorRequested = methodName.equals(t.getName()) || "<init>".equals(methodName);
        de.jare.javaparser.lite.MethodDecl m = null;
        for (de.jare.javaparser.lite.MethodDecl cand : t.getMethods()) {
            boolean nameHit = cand.getName().equals(methodName)
                    || (ctorRequested && cand.isConstructor());
            if (!nameHit) continue;
            if (!sigParams.isEmpty() && !signatureMatches(cand, sigParams)) continue;
            m = cand;
            break;
        }
        if (m == null) {
            throw new RewispException(ErrorType.METHOD_NOT_FOUND,
                    (ctorRequested ? "Constructor '" : "Method '") + methodName + "' not found in " + t.getName(),
                    Map.of("className", className, "methodName", methodName));
        }
        if (m.getBodyStart() < 0) {
            throw new RewispException(ErrorType.NO_BODY,
                    "Method '" + methodName + "' has no body (abstract or interface method).",
                    Map.of("className", className, "methodName", methodName));
        }
        // Einrueckung der Zeile, in der die '{' steht
        int bodyStart = m.getBodyStart();
        int lineStart = source.lastIndexOf('\n', bodyStart - 1) + 1;
        int p = lineStart;
        while (p < bodyStart && (source.charAt(p) == ' ' || source.charAt(p) == '\t')) p++;
        String methodIndent = source.substring(lineStart, p);
        String innerIndent = methodIndent + "    ";
        StringBuilder inner = new StringBuilder("\n");
        String body = newBody == null ? "" : newBody;
        for (String line : body.split("\r?\n", -1)) {
            inner.append(line.isBlank() ? "\n" : innerIndent + line + "\n");
        }
        inner.append(methodIndent);
        String result = source.substring(0, bodyStart + 1) + inner + source.substring(m.getBodyEnd() - 1);
        return de.jare.rewisp.edit.SourceCodeUtils.insertImports(result, importsToAdd);
    }

    /**
     * Sets the package declaration (move_class) — text-based splice, so the rest of the file
     * stays byte-exact (charset/line-endings preserved); afterwards the given imports are inserted.
     */
    public static String moveClassDecl(Path file, String oldPackage, String newPackage,
                                       List<String> importsToAdd) throws IOException {
        return moveClassDecl(de.jare.rewisp.util.SourceFiles.readText(file), oldPackage, newPackage, importsToAdd);
    }

    /** String-based variant of {@link #moveClassDecl(Path, String, String, List)}. */
    public static String moveClassDecl(String source, String oldPackage, String newPackage,
                                       List<String> importsToAdd) {
        if (oldPackage == null) oldPackage = "";
        if (newPackage == null) newPackage = "";
        String result = source;
        if (!oldPackage.isEmpty()) {
            String masked = maskLiteralsAndComments(source);
            java.util.regex.Pattern p = java.util.regex.Pattern
                    .compile("\\bpackage\\s+" + java.util.regex.Pattern.quote(oldPackage) + "\\s*;");
            java.util.regex.Matcher m = p.matcher(masked);
            if (m.find()) {
                int end = m.end();
                int lineEnd = end;
                while (lineEnd < masked.length() && (masked.charAt(lineEnd) == ' '
                        || masked.charAt(lineEnd) == '\t' || masked.charAt(lineEnd) == '\r')) lineEnd++;
                if (lineEnd < masked.length() && masked.charAt(lineEnd) == '\n') lineEnd++;
                String eol = masked.substring(end, lineEnd);
                String repl = newPackage.isEmpty() ? "" : "package " + newPackage + ";" + eol;
                result = result.substring(0, m.start()) + repl + result.substring(lineEnd);
            }
        } else if (!newPackage.isEmpty()) {
            // default package -> named package: package line at the very top
            result = "package " + newPackage + ";\n\n" + result;
        }
        return de.jare.rewisp.edit.SourceCodeUtils.insertImports(result, importsToAdd);
    }

    /** Result of retargeting class references after a move_class. */
    public record ClassRefUpdate(String content, boolean needsImport, int count) { }

    /**
     * Retargets references to a moved class in one file: rewrites the import line
     * ({@code import old.Fqn;} → {@code import new.Fqn;}, incl. static imports) and qualified
     * usages of the old FQN at the given reference sites. Unqualified usages (simple name) are
     * left as-is; when they occur and no import of the new FQN exists, {@code needsImport} is set.
     */
    public static ClassRefUpdate retargetClassRefs(String source, String oldFqn, String newFqn,
                                                   String simpleName, List<RefSite> sites) {
        String masked = maskLiteralsAndComments(source);
        int n = masked.length();
        List<Integer> lineStarts = new ArrayList<>();
        lineStarts.add(0);
        for (int i = 0; i < n; i++) {
            if (masked.charAt(i) == '\n') lineStarts.add(i + 1);
        }
        List<int[]> edits = new ArrayList<>(); // {start, end, isImport}
        List<String> replacements = new ArrayList<>();
        java.util.regex.Pattern imp = java.util.regex.Pattern
                .compile("\\bimport\\s+(?:static\\s+)?" + java.util.regex.Pattern.quote(oldFqn) + "\\b");
        java.util.regex.Matcher im = imp.matcher(masked);
        while (im.find()) {
            edits.add(new int[] { im.start(), im.end() });
            // nur den FQN-Teil ersetzen (static import a.Foo.CONST -> new.Foo.CONST)
            int fqnStart = im.start() + im.group().indexOf(oldFqn);
            replacements.add(newFqn);
            // adjust: replace only fqn part — store separately
            edits.set(edits.size() - 1, new int[] { fqnStart, fqnStart + oldFqn.length() });
        }
        java.util.regex.Pattern simple = java.util.regex.Pattern
                .compile("\\b" + java.util.regex.Pattern.quote(simpleName) + "\\b");
        java.util.regex.Pattern fqn = java.util.regex.Pattern
                .compile(java.util.regex.Pattern.quote(oldFqn) + "\\b");
        boolean needsImport = false;
        if (sites != null) {
            for (RefSite s : sites) {
                if (s.line() < 1 || s.line() > lineStarts.size()) continue;
                int lineStart = lineStarts.get(s.line() - 1);
                int lineEnd = s.line() < lineStarts.size() ? lineStarts.get(s.line()) - 1 : n;
                int from = Math.min(n, lineStart + Math.max(0, s.column() - 1));
                java.util.regex.Matcher fm = fqn.matcher(masked);
                fm.region(from, lineEnd);
                if (fm.find()) {
                    // qualifizierte Verwendung a.Foo -> new.Foo
                    edits.add(new int[] { fm.start(), fm.end() });
                    replacements.add(newFqn);
                    continue;
                }
                java.util.regex.Matcher sm = simple.matcher(masked);
                sm.region(from, lineEnd);
                if (sm.find()) {
                    char prev = sm.start() > 0 ? masked.charAt(sm.start() - 1) : '\0';
                    if (prev != '.') {
                        needsImport = true; // unqualifizierte Verwendung ohne Import
                    }
                }
            }
        }
        if (edits.isEmpty() && !needsImport) {
            return new ClassRefUpdate(source, false, 0);
        }
        StringBuilder sb = new StringBuilder(source);
        for (int i = edits.size() - 1; i >= 0; i--) {
            sb.replace(edits.get(i)[0], edits.get(i)[1], replacements.get(i));
        }
        return new ClassRefUpdate(sb.toString(), needsImport, edits.size());
    }

    /** A reference site: 1-based line and column where the accessed element starts. */
    public record RefSite(int line, int column) { }

    /** Result of a reference rename: new content plus the number of replaced occurrences. */
    public record RenameOccurrences(String content, int count) { }

    /**
     * Renames the identifier {@code oldName} exactly at the given reference sites (positioned by the
     * Spoon-typed reference search, applied as masked-text splice): for each site the first whole-word
     * occurrence of {@code oldName} on that line at or after the site column is replaced. String/char
     * literals, text blocks and comments are masked before matching, so they are never touched.
     * Additionally, on import lines the member part of a qualified import
     * ({@code import static p.Util.helper;}) is renamed when it matches.
     *
     * @param sites 1-based line/column pairs, may be empty
     */
    public static RenameOccurrences renameAtReferences(String source, String oldName, String newName,
                                                       List<RefSite> sites) {
        String masked = maskLiteralsAndComments(source);
        int n = masked.length();
        List<Integer> lineStarts = new ArrayList<>();
        lineStarts.add(0);
        for (int i = 0; i < n; i++) {
            if (masked.charAt(i) == '\n') {
                lineStarts.add(i + 1);
            }
        }
        java.util.regex.Pattern p = java.util.regex.Pattern
                .compile("\\b" + java.util.regex.Pattern.quote(oldName) + "\\b");
        java.util.TreeSet<Integer> hitStarts = new java.util.TreeSet<>();
        Map<Integer, Integer> hitEnds = new java.util.HashMap<>();
        if (sites != null) {
            for (RefSite s : sites) {
                if (s.line() < 1 || s.line() > lineStarts.size()) continue;
                int lineStart = lineStarts.get(s.line() - 1);
                int lineEnd = s.line() < lineStarts.size() ? lineStarts.get(s.line()) - 1 : n;
                int from = Math.min(n, lineStart + Math.max(0, s.column() - 1));
                java.util.regex.Matcher m = p.matcher(masked);
                m.region(from, lineEnd);
                if (m.find()) {
                    hitStarts.add(m.start());
                    hitEnds.put(m.start(), m.end());
                }
            }
        }
        // import lines: qualified member part (import static p.Util.helper; / import a.Foo;)
        for (int ln = 0; ln < lineStarts.size(); ln++) {
            int ls = lineStarts.get(ln);
            int le = ln + 1 < lineStarts.size() ? lineStarts.get(ln + 1) - 1 : n;
            String line = masked.substring(ls, le);
            if (!line.stripLeading().startsWith("import")) continue;
            java.util.regex.Matcher m = p.matcher(line);
            while (m.find()) {
                char prev = m.start() > 0 ? line.charAt(m.start() - 1) : '\0';
                if (prev == '.' || prev == ':') {
                    hitStarts.add(ls + m.start());
                    hitEnds.put(ls + m.start(), ls + m.end());
                }
            }
        }
        if (hitStarts.isEmpty()) {
            return new RenameOccurrences(source, 0);
        }
        StringBuilder sb = new StringBuilder(source);
        for (int start : hitStarts.descendingSet()) {
            sb.replace(start, hitEnds.get(start), newName);
        }
        return new RenameOccurrences(sb.toString(), hitStarts.size());
    }

    /** Brace-match on masked text: returns {openOffset, closeOffset} of the matching } or null. */
    public static int[] matchBraces(String masked, int openOffset) {
        int depth = 0;
        for (int i = openOffset; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) return new int[] { openOffset, i }; }
        }
        return null;
    }

    /**
     * Returns a copy of the source with the contents of comments, string/char literals and text
     * blocks replaced by spaces (newlines kept), so identifier matching never hits masked regions.
     */
    public static String maskLiteralsAndComments(String src) {
        char[] c = src.toCharArray();
        int i = 0;
        int n = c.length;
        while (i < n) {
            char ch = c[i];
            if (ch == '/' && i + 1 < n && c[i + 1] == '/') {
                while (i < n && c[i] != '\n') { c[i] = ' '; i++; }
            } else if (ch == '/' && i + 1 < n && c[i + 1] == '*') {
                c[i] = ' '; c[i + 1] = ' '; i += 2;
                while (i < n && !(c[i] == '*' && i + 1 < n && c[i + 1] == '/')) {
                    if (c[i] != '\n') c[i] = ' ';
                    i++;
                }
                if (i < n) { c[i] = ' '; c[i + 1] = ' '; i += 2; }
            } else if (ch == '"' && i + 2 < n && c[i + 1] == '"' && c[i + 2] == '"') {
                // text block
                c[i] = ' '; c[i + 1] = ' '; c[i + 2] = ' '; i += 3;
                while (i < n && !(c[i] == '"' && i + 2 < n && c[i + 1] == '"' && c[i + 2] == '"')) {
                    if (c[i] != '\n') c[i] = ' ';
                    i++;
                }
                if (i < n) { c[i] = ' '; c[i + 1] = ' '; c[i + 2] = ' '; i += 3; }
            } else if (ch == '"') {
                c[i] = ' '; i++;
                while (i < n && c[i] != '"') {
                    if (c[i] == '\\') { c[i] = ' '; i++; if (i < n && c[i] != '\n') { c[i] = ' '; i++; } }
                    else { if (c[i] != '\n') c[i] = ' '; i++; }
                }
                if (i < n) { c[i] = ' '; i++; }
            } else if (ch == '\'') {
                c[i] = ' '; i++;
                while (i < n && c[i] != '\'') {
                    if (c[i] == '\\') { c[i] = ' '; i++; if (i < n && c[i] != '\n') { c[i] = ' '; i++; } }
                    else { if (c[i] != '\n') c[i] = ' '; i++; }
                }
                if (i < n) { c[i] = ' '; i++; }
            } else {
                i++;
            }
        }
        return new String(c);
    }
}
