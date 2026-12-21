/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.lite;

import java.io.IOException;
import java.nio.file.Files;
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

    /** Parses one source file into the lite model (never throws on syntax errors — they become ERROR nodes). */
    public static LiteCompilationUnit parse(Path file) throws IOException {
        String source = Files.readString(file);
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        unit.setSourceFile(file.toString());
        return unit;
    }

    /** Finds a type by simple name, nested name ({@code Outer.Inner} / {@code Outer$Inner}) or FQN. */
    public static TypeDecl findType(LiteCompilationUnit unit, String className) {
        String pkg = unit.getPackageName() == null ? "" : unit.getPackageName();
        return findType(unit.getTypes(), className, pkg);
    }

    private static TypeDecl findType(List<TypeDecl> types, String className, String prefix) {
        for (TypeDecl t : types) {
            String fqn = prefix.isEmpty() ? t.getName() : prefix + "." + t.getName();
            if (className.equals(t.getName()) || className.equals(fqn)
                    || className.equals(prefix.isEmpty() ? t.getName() : prefix + "$" + t.getName())) {
                return t;
            }
            TypeDecl nested = findType(t.getNestedTypes(), className, fqn);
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
        LiteCompilationUnit unit = parse(file);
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
}
