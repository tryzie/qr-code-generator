package com.eventdrop.utils;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.eventdrop.config.AppConfig;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Utils {
    public static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    public static final DateTimeFormatter ISO_UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private Utils() {}

    public static String toJsonString(Object o) {
        try { return MAPPER.writeValueAsString(o); }
        catch (Exception e) { throw new IllegalStateException("JSON serialisation failed", e); }
    }

    public static FlexicoreHashMap toHashMap(String json) {
        if (json == null || json.isBlank()) return new FlexicoreHashMap();
        try {
            Map<String, Object> m = MAPPER.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
            return new FlexicoreHashMap(m);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid JSON", e);
        }
    }

    public static String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** Short, unambiguous uppercase code (no 0/O/1/I). */
    public static String randomCode(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(CODE_ALPHABET[RANDOM.nextInt(CODE_ALPHABET.length)]);
        return sb.toString();
    }

    public static String randomDigits(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(RANDOM.nextInt(10));
        return sb.toString();
    }

    public static String uid(String prefix) {
        return prefix + "_" + randomToken(15);
    }

    public static String sha256Hex(String s) {
        return sha256Hex(s.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Normalises a phone number to international digits, e.g. 0712345678 / +254712345678 / 712345678 -> 254712345678.
     * Returns null if it doesn't look like a phone number.
     */
    public static Long sanitizePhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("[^0-9+]", "");
        if (digits.startsWith("+")) digits = digits.substring(1);
        else if (digits.startsWith("00")) digits = digits.substring(2);
        else if (digits.startsWith("0")) digits = AppConfig.defaultCountryCode + digits.substring(1);
        else if (digits.length() <= 9) digits = AppConfig.defaultCountryCode + digits;
        if (!digits.matches("[0-9]{10,15}")) return null;
        return Long.parseLong(digits);
    }

    public static boolean isValidEmail(String email) {
        return email != null && email.length() <= 150 && email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    }

    public static LocalDateTime nowUtc() { return LocalDateTime.now(ZoneOffset.UTC); }

    public static String isoUtc(LocalDateTime t) { return t == null ? null : t.format(ISO_UTC); }

    /**
     * Accepts "2026-12-01T18:00:00Z", "2026-12-01T21:00:00+03:00", "2026-12-01T18:00" (treated as UTC) or "2026-12-01".
     * Returns a UTC LocalDateTime, or null for blank input.
     */
    public static LocalDateTime parseDateTime(Object value) {
        if (value == null) return null;
        String s = value.toString().trim();
        if (s.isEmpty()) return null;
        try { return OffsetDateTime.parse(s).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(); }
        catch (Exception ignored) { }
        try { return Instant.parse(s).atOffset(ZoneOffset.UTC).toLocalDateTime(); }
        catch (Exception ignored) { }
        try { return LocalDateTime.parse(s); }
        catch (Exception ignored) { }
        try { return LocalDate.parse(s).atStartOfDay(); }
        catch (Exception ignored) { }
        throw new IllegalArgumentException("Invalid date/time: " + s);
    }

    public static String sanitizeFilename(String name) {
        if (name == null) return "file";
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        base = base.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (base.isEmpty() || base.equals(".") || base.equals("..")) base = "file";
        return base.length() > 120 ? base.substring(base.length() - 120) : base;
    }

    public static String humanBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        String[] u = {"KB", "MB", "GB", "TB"};
        double v = bytes;
        int i = -1;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return String.format("%.1f %s", v, u[i]);
    }

    public static String htmlEscape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    public static String jsonEscape(String s) {
        String q = toJsonString(s == null ? "" : s);
        return q.substring(1, q.length() - 1);
    }
}
