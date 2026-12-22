/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.lite;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import de.jare.rewisp.api.RewispException;
import de.jare.rewisp.model.ErrorType;

/**
 * Minimal signature matcher for Lite recipes, MethodMatcher-like syntax:
 * {@code <TypePattern>.<methodName>(<ArgsPattern>)} — e.g. {@code com.foo.Bar#baz(..)} or
 * {@code com.foo.*.*(int, ..)}. In the type pattern {@code *} matches one package segment,
 * {@code **} any number of segments; in the args pattern {@code ..} means "any arguments",
 * otherwise a comma-separated list of (erased) parameter types, each supporting {@code *}.
 *
 * @author Janusch Rentenatus
 */
public final class LiteSignatureMatcher {

    private final String typeRegex;
    private final String namePattern;
    private final List<String> argPatterns; // null = ".." (any)
    private final boolean anyArgs;

    /** The method-name part of the pattern (may be "*"). */
    public String namePattern() { return namePattern; }

    private LiteSignatureMatcher(String typeRegex, String namePattern, List<String> argPatterns, boolean anyArgs) {
        this.typeRegex = typeRegex;
        this.namePattern = namePattern;
        this.argPatterns = argPatterns;
        this.anyArgs = anyArgs;
    }

    /** Parses and validates a pattern; throws INVALID_PARAMS on malformed input. */
    public static LiteSignatureMatcher parse(String pattern, Map<String, Object> errorContext) {
        if (pattern == null || pattern.isBlank()) {
            throw new RewispException(ErrorType.INVALID_PARAMS, "pattern must not be blank",
                    errorContext == null ? Map.of() : errorContext);
        }
        String p = pattern.trim();
        int open = p.indexOf('(');
        int close = p.lastIndexOf(')');
        if (open < 0 || close < 0 || close < open) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Invalid method pattern '" + pattern + "' (expected <Type>.<name>(<args>))",
                    withPattern(errorContext, pattern));
        }
        String head = p.substring(0, open).trim();
        String args = p.substring(open + 1, close).trim();
        String namePattern;
        String typePattern;
        int hash = head.indexOf('#');
        int dot = head.lastIndexOf('.');
        if (hash >= 0) {
            typePattern = head.substring(0, hash);
            namePattern = head.substring(hash + 1);
        } else if (dot >= 0) {
            typePattern = head.substring(0, dot);
            namePattern = head.substring(dot + 1);
        } else {
            typePattern = "";
            namePattern = head;
        }
        if (namePattern.isEmpty()) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Invalid method pattern '" + pattern + "' (empty method name)",
                    withPattern(errorContext, pattern));
        }
        List<String> argPatterns = null;
        boolean anyArgs = false;
        if (args.equals("..")) {
            anyArgs = true;
        } else if (!args.isEmpty()) {
            argPatterns = new ArrayList<>();
            for (String a : args.split(",")) {
                argPatterns.add(a.trim());
            }
        } else {
            argPatterns = List.of();
        }
        return new LiteSignatureMatcher(typeRegex(typePattern), namePattern, argPatterns, anyArgs);
    }

    /** Validates a pattern without keeping the instance (early typo failure). */
    public static void validate(String pattern, Map<String, Object> errorContext) {
        if (pattern == null || pattern.isBlank()) return;
        parse(pattern, errorContext);
    }

    private static Map<String, Object> withPattern(Map<String, Object> ctx, String pattern) {
        Map<String, Object> m = new java.util.LinkedHashMap<>(ctx == null ? Map.of() : ctx);
        m.put("pattern", pattern);
        return m;
    }

    private static String typeRegex(String typePattern) {
        if (typePattern.isEmpty()) return ".*";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < typePattern.length(); i++) {
            char c = typePattern.charAt(i);
            if (c == '*') {
                if (i + 1 < typePattern.length() && typePattern.charAt(i + 1) == '*') {
                    sb.append(".*");
                    i++;
                } else {
                    sb.append("[^.]*");
                }
            } else {
                sb.append(java.util.regex.Pattern.quote(String.valueOf(c)));
            }
        }
        return sb.toString();
    }

    /** Type-only match (for selecting target classes of a pattern). */
    public boolean matchesType(String typeFqn) {
        return typeFqn != null && typeFqn.matches(typeRegex);
    }

    /** Matches against a type FQN, a method name and the erased param types. */
    public boolean matches(String typeFqn, String methodName, List<String> erasedParamTypes) {
        if (typeFqn != null && !typeFqn.matches(typeRegex)) return false;
        if (!namePattern.equals("*") && !namePattern.equals(methodName)) return false;
        if (anyArgs) return true;
        if (argPatterns == null || argPatterns.size() != erasedParamTypes.size()) return false;
        for (int i = 0; i < argPatterns.size(); i++) {
            if (!argMatches(argPatterns.get(i), erasedParamTypes.get(i))) return false;
        }
        return true;
    }

    private static boolean argMatches(String pattern, String erasedType) {
        if (pattern.equals("..") || pattern.equals("*")) return true;
        if (pattern.contains("*")) {
            String regex = java.util.regex.Pattern.quote(pattern).replace("\\*", "\\E.*\\Q");
            return erasedType != null && erasedType.matches(regex);
        }
        return pattern.equals(erasedType);
    }

    /** Erases a type expression to its simple name without generics (for arg matching). */
    public static String erase(String type) {
        if (type == null) return "";
        String t = type.trim();
        int lt = t.indexOf('<');
        if (lt >= 0) t = t.substring(0, lt);
        int dot = t.lastIndexOf('.');
        if (dot >= 0) t = t.substring(dot + 1);
        return t.trim();
    }
}
