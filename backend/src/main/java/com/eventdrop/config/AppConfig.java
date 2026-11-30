package com.eventdrop.config;

import org.w3c.dom.Document;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Typed, read-only view over conf.xml. Call {@link #load(String)} once at startup. */
public final class AppConfig {
    private static Document doc;

    // UNDERTOW
    public static String restHost;
    public static int restPort;
    public static int ioThreads;
    public static int workerThreads;
    public static boolean displayEndpoints;
    public static String restBasePath;
    public static String portalBasePath;
    public static String publicUrl;
    public static boolean trustProxyHeaders;
    public static List<String> corsAllowedOrigins;
    public static String portalDirectory;

    // DB
    public static String dbHost, dbPort, dbName, dbUser, dbPassword;
    public static boolean showSql;
    public static int poolInitial, poolMax;
    public static long poolConnTimeoutMs, poolIdleTimeoutMs, poolKeepaliveMs;

    // SECURITY
    public static String jwtSecret;
    public static Duration jwtExpiry;
    public static Duration signedUrlExpiry;

    // BOOTSTRAP ADMIN
    public static String adminName, adminEmail, adminPassword;

    // STORAGE
    public static Path storageRoot;
    public static boolean keepLocalCopyAfterSync;
    public static int syncMaxAttempts;
    public static boolean googleEnabled, onedriveEnabled, dropboxEnabled;
    public static String googleClientId, googleClientSecret;
    public static String onedriveClientId, onedriveClientSecret, onedriveAuthority;
    public static String dropboxClientId, dropboxClientSecret;
    public static String cloudRootFolder;

    // LIMITS
    public static long globalMaxFileSize;
    public static long chunkSize;
    public static Duration uploadSessionExpiry;
    public static long defaultMaxFileSize;
    public static int publicRateLimitPerMinute;

    // MESSAGING
    public static int otpLength, otpExpiryMinutes, otpMaxAttempts;
    public static String defaultCountryCode;
    public static String emailMode, smtpHost, smtpUser, smtpPassword, emailFrom, emailFromName;
    public static int smtpPort;
    public static boolean smtpStartTls;
    public static String smsMode, smsUrl, smsMethod, smsContentType, smsAuthHeaderName, smsAuthHeaderValue, smsBodyTemplate;

    // WEBHOOKS
    public static int webhookMaxAttempts, webhookTimeoutSeconds;

    // MEDIA
    public static String ffmpegPath, ffprobePath;
    public static int thumbnailSize;
    public static int displaySize;

    // AI TAGGING
    public static boolean aiTaggingEnabled;
    public static String aiProvider, aiModel, aiApiKey;
    public static int aiMaxPerMinute;

    // FACE SEARCH
    public static boolean faceSearchEnabled;
    public static Path faceModelsDir;
    public static double faceMatchThreshold;
    public static int faceMinPx;

    private AppConfig() {}

    public static void load(String confPath) throws Exception {
        Path confFile = Path.of(confPath).toAbsolutePath();
        Path baseDir = confFile.getParent();

        // keys live under the storage root; read it before decrypting anything
        org.w3c.dom.Document raw = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(confFile.toFile());
        String root = ConfXMLHandler.readValue(raw, "//STORAGE/LOCAL_ROOT");
        storageRoot = baseDir.resolve(root == null || root.isBlank() ? "files_storage" : root).normalize();
        AESUtils.init(storageRoot.resolve("keys"));

        doc = ConfXMLHandler.processAndEncrypt(confFile.toString());

        restHost = str("//UNDERTOW/HOST/@REST", "0.0.0.0");
        restPort = num("//UNDERTOW/PORT/@REST", 9010);
        ioThreads = num("//UNDERTOW/@IO_THREAD_POOL", 4);
        workerThreads = num("//UNDERTOW/@WORKER_THREAD_POOL", 40);
        displayEndpoints = yes("//UNDERTOW/@DISPLAY_ENDPOINTS", true);
        restBasePath = trimSlash(str("//UNDERTOW/BASE_PATH/@REST", "/api/rest"));
        portalBasePath = trimSlash(str("//UNDERTOW/BASE_PATH/@PORTAL", "/portal"));
        publicUrl = trimSlash(str("//UNDERTOW/PUBLIC_URL", "http://localhost:" + restPort));
        trustProxyHeaders = yes("//UNDERTOW/TRUST_PROXY_HEADERS", false);
        corsAllowedOrigins = Arrays.stream(str("//UNDERTOW/CORS_ALLOWED_ORIGINS", "").split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        portalDirectory = baseDir.resolve(str("//UNDERTOW/PORTAL_DIRECTORY", "portal")).normalize().toString();

        dbHost = str("//DB/HOST", "localhost");
        dbPort = str("//DB/PORT", "5432");
        dbName = str("//DB/DATABASE_NAME", "eventdrop");
        dbUser = str("//DB/USERNAME", "postgres");
        dbPassword = str("//DB/PASSWORD", "");
        showSql = yes("//DB/SHOW_SQL", false);
        poolInitial = num("//DB/SLING_RING/INITIAL_POOL_SIZE/@VALUE", 10);
        poolMax = num("//DB/SLING_RING/MAXIMUM_POOL_SIZE/@VALUE", 20)
                + num("//DB/SLING_RING/EXTRA_CONNS_SIZE/@VALUE", 0);
        poolConnTimeoutMs = Math.max(250, duration("//DB/SLING_RING/FIND_FREE_CONN_AFTER", Duration.ofMillis(1500)).toMillis());
        poolIdleTimeoutMs = Math.max(10_000, duration("//DB/SLING_RING/DOWNSIZE_AFTER", Duration.ofMinutes(2)).toMillis());
        poolKeepaliveMs = Math.max(30_000, duration("//DB/SLING_RING/PING_AFTER", Duration.ofMinutes(60)).toMillis());

        jwtSecret = str("//SECURITY/JWT_SECRET", "");
        if (jwtSecret.length() < 32) {
            throw new IllegalStateException("conf.xml SECURITY/JWT_SECRET must be at least 32 characters");
        }
        jwtExpiry = duration("//SECURITY/JWT_EXPIRY", Duration.ofHours(12));
        signedUrlExpiry = duration("//SECURITY/SIGNED_URL_EXPIRY", Duration.ofHours(6));

        adminName = str("//BOOTSTRAP_ADMIN/FULL_NAME", "System Admin");
        adminEmail = str("//BOOTSTRAP_ADMIN/EMAIL", "");
        adminPassword = str("//BOOTSTRAP_ADMIN/PASSWORD", "");

        keepLocalCopyAfterSync = yes("//STORAGE/KEEP_LOCAL_COPY_AFTER_SYNC", true);
        syncMaxAttempts = num("//STORAGE/SYNC_MAX_ATTEMPTS/@VALUE", 8);
        cloudRootFolder = str("//STORAGE/CLOUD_ROOT_FOLDER", "EventDrop");
        googleEnabled = yes("//STORAGE/GOOGLE_DRIVE/@ENABLED", false);
        googleClientId = str("//STORAGE/GOOGLE_DRIVE/CLIENT_ID", "");
        googleClientSecret = str("//STORAGE/GOOGLE_DRIVE/CLIENT_SECRET", "");
        onedriveEnabled = yes("//STORAGE/ONEDRIVE/@ENABLED", false);
        onedriveAuthority = str("//STORAGE/ONEDRIVE/@AUTHORITY_TENANT", "common");
        onedriveClientId = str("//STORAGE/ONEDRIVE/CLIENT_ID", "");
        onedriveClientSecret = str("//STORAGE/ONEDRIVE/CLIENT_SECRET", "");
        dropboxEnabled = yes("//STORAGE/DROPBOX/@ENABLED", false);
        dropboxClientId = str("//STORAGE/DROPBOX/CLIENT_ID", "");
        dropboxClientSecret = str("//STORAGE/DROPBOX/CLIENT_SECRET", "");

        globalMaxFileSize = bytes("//LIMITS/GLOBAL_MAX_FILE_SIZE", 2048L << 20);
        chunkSize = Math.max(256 * 1024, Math.min(bytes("//LIMITS/CHUNK_SIZE", 5L << 20), 32L << 20));
        uploadSessionExpiry = duration("//LIMITS/UPLOAD_SESSION_EXPIRY", Duration.ofHours(24));
        defaultMaxFileSize = Math.min(bytes("//LIMITS/DEFAULT_MAX_FILE_SIZE", 500L << 20), globalMaxFileSize);
        publicRateLimitPerMinute = num("//LIMITS/PUBLIC_RATE_LIMIT/@PER_MINUTE", 300);

        otpLength = num("//MESSAGING/OTP/@LENGTH", 6);
        otpExpiryMinutes = num("//MESSAGING/OTP/@EXPIRY_MINUTES", 10);
        otpMaxAttempts = num("//MESSAGING/OTP/@MAX_ATTEMPTS", 5);
        defaultCountryCode = str("//MESSAGING/DEFAULT_COUNTRY_CODE", "254");
        emailMode = str("//MESSAGING/EMAIL/@MODE", "LOG").toUpperCase();
        smtpHost = str("//MESSAGING/EMAIL/SMTP_HOST", "");
        smtpPort = num("//MESSAGING/EMAIL/SMTP_PORT", 587);
        smtpStartTls = yes("//MESSAGING/EMAIL/STARTTLS", true);
        smtpUser = str("//MESSAGING/EMAIL/USERNAME", "");
        smtpPassword = str("//MESSAGING/EMAIL/PASSWORD", "");
        emailFrom = str("//MESSAGING/EMAIL/FROM_ADDRESS", "no-reply@eventdrop.local");
        emailFromName = str("//MESSAGING/EMAIL/FROM_NAME", "EventDrop");
        smsMode = str("//MESSAGING/SMS/@MODE", "LOG").toUpperCase();
        smsUrl = str("//MESSAGING/SMS/URL", "");
        smsMethod = str("//MESSAGING/SMS/METHOD", "POST");
        smsContentType = str("//MESSAGING/SMS/CONTENT_TYPE", "application/json");
        smsAuthHeaderName = str("//MESSAGING/SMS/AUTH_HEADER_NAME", "");
        smsAuthHeaderValue = str("//MESSAGING/SMS/AUTH_HEADER_VALUE", "");
        smsBodyTemplate = str("//MESSAGING/SMS/BODY_TEMPLATE", "{\"to\":\"{phone}\",\"message\":\"{message}\"}");

        webhookMaxAttempts = num("//WEBHOOKS/@MAX_ATTEMPTS", 10);
        webhookTimeoutSeconds = num("//WEBHOOKS/@TIMEOUT_SECONDS", 10);

        ffmpegPath = str("//MEDIA_PROCESSING/@FFMPEG_PATH", "ffmpeg");
        ffprobePath = str("//MEDIA_PROCESSING/@FFPROBE_PATH", "ffprobe");
        thumbnailSize = num("//MEDIA_PROCESSING/@THUMBNAIL_SIZE", 480);
        displaySize = num("//MEDIA_PROCESSING/@DISPLAY_SIZE", 1920);

        aiTaggingEnabled = yes("//AI_TAGGING/@ENABLED", false);
        aiProvider = str("//AI_TAGGING/@PROVIDER", "CLAUDE").toUpperCase();
        aiModel = str("//AI_TAGGING/@MODEL", "claude-opus-5-5");
        aiApiKey = str("//AI_TAGGING/API_KEY", "");
        aiMaxPerMinute = num("//AI_TAGGING/@MAX_PER_MINUTE", 30);

        faceSearchEnabled = yes("//FACE_SEARCH/@ENABLED", false);
        faceModelsDir = baseDir.resolve(str("//FACE_SEARCH/@MODELS_DIR", "files_storage/models")).normalize();
        faceMatchThreshold = Double.parseDouble(str("//FACE_SEARCH/@MATCH_THRESHOLD", "0.38"));
        faceMinPx = num("//FACE_SEARCH/@MIN_FACE_PX", 24);
    }

    public static String getDbUrl() {
        return "jdbc:postgresql://" + dbHost + ":" + dbPort + "/" + dbName;
    }

    public static String restUrl() { return publicUrl + restBasePath; }

    public static String portalUrl() { return publicUrl + portalBasePath; }

    // ---- helpers ----
    private static String str(String xp, String def) {
        String v = ConfXMLHandler.readValue(doc, xp);
        return v == null || v.isEmpty() ? def : v;
    }

    private static int num(String xp, int def) {
        String v = ConfXMLHandler.readValue(doc, xp);
        return v == null || v.isBlank() ? def : Integer.parseInt(v.trim());
    }

    private static boolean yes(String xp, boolean def) {
        String v = ConfXMLHandler.readValue(doc, xp);
        if (v == null || v.isBlank()) return def;
        return v.equalsIgnoreCase("YES") || v.equalsIgnoreCase("TRUE") || v.equals("1");
    }

    /** Elements of the form &lt;X TIME_UNIT="MINUTES" VALUE="2"/&gt; */
    private static Duration duration(String xp, Duration def) {
        String v = ConfXMLHandler.readValue(doc, xp + "/@VALUE");
        if (v == null || v.isBlank()) return def;
        String unit = ConfXMLHandler.readValue(doc, xp + "/@TIME_UNIT");
        TimeUnit tu = unit == null || unit.isBlank() ? TimeUnit.SECONDS : TimeUnit.valueOf(unit.trim().toUpperCase());
        return Duration.ofMillis(tu.toMillis(Long.parseLong(v.trim())));
    }

    /** Elements of the form &lt;X UNIT="MB" VALUE="500"/&gt; */
    private static long bytes(String xp, long def) {
        String v = ConfXMLHandler.readValue(doc, xp + "/@VALUE");
        if (v == null || v.isBlank()) return def;
        String unit = ConfXMLHandler.readValue(doc, xp + "/@UNIT");
        long n = Long.parseLong(v.trim());
        return switch (unit == null ? "B" : unit.trim().toUpperCase()) {
            case "KB" -> n << 10;
            case "MB" -> n << 20;
            case "GB" -> n << 30;
            default -> n;
        };
    }

    private static String trimSlash(String s) {
        String out = s.trim();
        while (out.endsWith("/")) out = out.substring(0, out.length() - 1);
        return out;
    }
}
