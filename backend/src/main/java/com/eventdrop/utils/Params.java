package com.eventdrop.utils;

import com.eventdrop.http.ApiException;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import java.time.LocalDateTime;

/** Typed, validating readers for request bodies and DB rows. */
public final class Params {
    private Params() {}

    public static boolean has(FlexicoreHashMap m, String k) { return m.containsKey(k); }

    /** Trimmed string; null when absent or blank. */
    public static String str(FlexicoreHashMap m, String k) {
        Object v = m.get(k);
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    public static String str(FlexicoreHashMap m, String k, int maxLen) {
        String s = str(m, k);
        if (s != null && s.length() > maxLen) throw ApiException.badRequest(k + " must be at most " + maxLen + " characters");
        return s;
    }

    public static String required(FlexicoreHashMap m, String k, int maxLen) {
        String s = str(m, k, maxLen);
        if (s == null) throw ApiException.badRequest(k + " is required");
        return s;
    }

    public static Long lng(FlexicoreHashMap m, String k) { return asLong(m.get(k), k); }

    public static Integer integer(FlexicoreHashMap m, String k) {
        Long l = lng(m, k);
        if (l == null) return null;
        if (l > Integer.MAX_VALUE) throw ApiException.badRequest(k + " is too large");
        return l.intValue();
    }

    /** Non-negative number or null (blank/null = unlimited). */
    public static Long limit(FlexicoreHashMap m, String k) {
        Long l = lng(m, k);
        if (l != null && l < 0) throw ApiException.badRequest(k + " cannot be negative");
        return l;
    }

    public static Boolean bool(FlexicoreHashMap m, String k) {
        Object v = m.get(k);
        if (v == null || v.toString().isBlank()) return null;
        if (v instanceof Boolean b) return b;
        String s = v.toString().trim();
        if (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("yes") || s.equals("1")) return true;
        if (s.equalsIgnoreCase("false") || s.equalsIgnoreCase("no") || s.equals("0")) return false;
        throw ApiException.badRequest(k + " must be true or false");
    }

    public static LocalDateTime dateTime(FlexicoreHashMap m, String k) {
        try { return Utils.parseDateTime(m.get(k)); }
        catch (IllegalArgumentException e) { throw ApiException.badRequest(k + ": " + e.getMessage()); }
    }

    public static <E extends Enum<E>> E enumValue(FlexicoreHashMap m, String k, Class<E> type) {
        String s = str(m, k);
        if (s == null) return null;
        try { return Enum.valueOf(type, s.toUpperCase()); }
        catch (IllegalArgumentException e) {
            throw ApiException.badRequest(k + " must be one of " + java.util.Arrays.toString(type.getEnumConstants()));
        }
    }

    public static Long asLong(Object v) { return asLong(v, "value"); }

    private static Long asLong(Object v, String k) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        String s = v.toString().trim();
        if (s.isEmpty()) return null;
        try { return Long.parseLong(s); }
        catch (NumberFormatException e) {
            try { return (long) Double.parseDouble(s); }
            catch (NumberFormatException e2) { throw ApiException.badRequest(k + " must be a number"); }
        }
    }

    public static long asLong(Object v, long def) { Long l = asLong(v); return l == null ? def : l; }

    public static boolean asBool(Object v) { return v instanceof Boolean b ? b : v != null && "true".equalsIgnoreCase(v.toString()); }
}
