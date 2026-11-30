package com.eventdrop.services;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.models.beta.messages.BetaBase64ImageSource;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaImageBlockParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.beta.messages.StructuredMessageCreateParams;
import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.WebhookEvent;
import com.eventdrop.db.Db;
import com.eventdrop.http.RateLimiter;
import com.eventdrop.storage.LocalStorage;
import com.eventdrop.utils.Params;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import net.coobird.thumbnailator.Thumbnails;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Labels uploads with Claude: search tags, a one-line description, a people count, and a family-friendly check.
 * Runs in the background (workers/BackgroundWorkers) only for events whose host turned AI tagging on.
 * The image sent is the 1024px copy of the upload (the poster frame for videos); the original never leaves the server.
 */
public final class AiTaggingService {

    /** Structured output Claude must return. */
    public record AiLabels(
            @JsonPropertyDescription("Up to 8 short lowercase search tags: scene, activity, objects, setting, mood. One or two words each.")
            List<String> tags,
            @JsonPropertyDescription("One plain sentence describing the photo, at most 25 words. Do not name or identify people.")
            String description,
            @JsonPropertyDescription("How many people are clearly visible.")
            int peopleCount,
            @JsonPropertyDescription("True only if the image is unsuitable for a family-friendly event gallery: nudity, sexual content, graphic violence or injury, hateful symbols, or illegal drug use.")
            boolean flagged,
            @JsonPropertyDescription("If flagged, a short neutral reason (under 15 words); otherwise an empty string.")
            String flagReason) {}

    /** Seam for tests and the MOCK provider. */
    public interface Labeler { Optional<AiLabels> label(byte[] jpeg, String caption) throws Exception; }

    private static final String SYSTEM_PROMPT = """
            You label photos and video stills that guests upload at events such as weddings, parties, graduations and \
            conferences, so the host can search and organise them.
            Describe what is visible. Never identify people or guess names, ages, ethnicity, religion, health or other \
            personal traits. Tags should be things a host would search for, e.g. "first dance", "cake", "speech", "group photo", \
            "sunset", "dancing", "kids", "venue". Set flagged only for content that would be inappropriate in a shared \
            family-friendly gallery; ordinary party scenes, drinks, swimwear and affectionate couples are fine.""";

    private static Labeler labeler;
    private static volatile String lastConfigError;

    private AiTaggingService() {}

    public static boolean available() { return AppConfig.aiTaggingEnabled && labeler != null; }

    public static void init() {
        if (!AppConfig.aiTaggingEnabled) return;
        if ("MOCK".equals(AppConfig.aiProvider)) {
            labeler = (jpeg, caption) -> Optional.of(new AiLabels(List.of("people", "celebration", "indoor"),
                    "Guests gathered at an event.", 2, caption != null && caption.contains("#flagme"), caption != null && caption.contains("#flagme") ? "Test flag" : ""));
            System.out.println("[ai] tagging enabled with the MOCK provider (no API calls)");
            return;
        }
        AnthropicClient client;
        try {
            client = AppConfig.aiApiKey.isBlank()
                    ? AnthropicOkHttpClient.fromEnv()
                    : AnthropicOkHttpClient.builder().apiKey(AppConfig.aiApiKey).build();
        } catch (Exception e) {
            lastConfigError = "No Anthropic API key: set AI_TAGGING/API_KEY in conf.xml or ANTHROPIC_API_KEY";
            System.err.println("[ai] tagging disabled. " + lastConfigError + " (" + e.getMessage() + ")");
            return;
        }
        labeler = (jpeg, caption) -> claudeLabel(client, jpeg, caption);
        System.out.println("[ai] tagging enabled with " + AppConfig.aiModel);
    }

    /** For tests. */
    public static void useLabeler(Labeler l) { labeler = l; }

    private static Optional<AiLabels> claudeLabel(AnthropicClient client, byte[] jpeg, String caption) {
        String instruction = "Label this upload." + (caption == null || caption.isBlank() ? ""
                : " The guest's caption, for context only (it may be inaccurate): \"" + caption.replace("\"", "'") + "\"");
        StructuredMessageCreateParams<AiLabels> params = MessageCreateParams.builder()
                .model(AppConfig.aiModel)
                .maxTokens(4000L)
                .system(SYSTEM_PROMPT)
                .outputConfig(AiLabels.class, BetaOutputConfig.Effort.LOW)
                // server-side refusal fallback: if the model declines, the API retries on a fallback model
                .addBeta("server-side-fallback-2026-07-01")
                .fallbacksDefault()
                .addUserMessageOfContentBlockParams(List.of(
                        BetaContentBlockParam.ofImage(BetaImageBlockParam.builder()
                                .source(BetaBase64ImageSource.builder()
                                        .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                                        .data(Base64.getEncoder().encodeToString(jpeg))
                                        .build())
                                .build()),
                        BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(instruction).build())))
                .build();

        var response = client.beta().messages().create(params);
        if (response.stopReason().isPresent() && response.stopReason().get().equals(BetaStopReason.REFUSAL)) {
            return Optional.empty();
        }
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(typed -> typed.text())
                .findFirst();
    }

    // ------------------------------------------------------------------ worker
    public static void tagDue() {
        if (!available()) return;
        FlexicoreArrayList due = Db.list("""
                SELECT m.id, m.media_uid, m.event_id, m.media_type, m.caption, m.thumbnail_path, m.display_path, m.local_path,
                       m.moderation_status, m.ai_attempts, s.ai_hold_flagged
                FROM like_media m JOIN like_event_settings s ON s.event_id = m.event_id
                WHERE m.ai_status = 'PENDING' AND m.status = 'ACTIVE' AND s.ai_tagging_enabled = TRUE
                  AND (m.ai_next_attempt_at IS NULL OR m.ai_next_attempt_at <= NOW())
                ORDER BY m.id LIMIT 10""");
        for (FlexicoreHashMap m : due) {
            try {
                RateLimiter.check("ai-tagging", AppConfig.aiMaxPerMinute);
            } catch (Exception limited) {
                return; // resume next tick
            }
            tagOne(m);
        }
    }

    static void tagOne(FlexicoreHashMap m) {
        long id = Params.asLong(m.get("id"));
        int attempts = ((Number) m.get("ai_attempts")).intValue() + 1;
        try {
            byte[] jpeg = imageFor(m);
            if (jpeg == null) {
                Db.exec("UPDATE like_media SET ai_status = 'SKIPPED', ai_error = 'No image available to label' WHERE id = ?", id);
                return;
            }
            Optional<AiLabels> result = labeler.label(jpeg, m.getStringValue("caption"));
            if (result.isEmpty()) {
                Db.exec("UPDATE like_media SET ai_status = 'SKIPPED', ai_attempts = ?, ai_error = 'The model declined to label this upload' WHERE id = ?", attempts, id);
                return;
            }
            AiLabels labels = result.get();
            List<String> tags = cleanTags(labels.tags());
            boolean flagged = labels.flagged();
            boolean hold = flagged && Params.asBool(m.get("ai_hold_flagged")) && "APPROVED".equals(m.getStringValue("moderation_status"));
            Db.tx(() -> {
                Db.exec("DELETE FROM like_media_tags WHERE media_id = ? AND source = 'AI'", id);
                for (String t : tags) {
                    Db.exec("INSERT INTO like_media_tags (media_id, event_id, tag) VALUES (?, ?, ?) ON CONFLICT (media_id, tag) DO NOTHING",
                            id, m.get("event_id"), t);
                }
                Db.exec("""
                        UPDATE like_media SET ai_status = 'DONE', ai_attempts = ?, ai_error = NULL, ai_description = ?, ai_people_count = ?,
                               ai_flagged = ?, ai_flag_reason = ?""" + (hold ? ", moderation_status = 'PENDING'" : "") + " WHERE id = ?",
                        attempts, truncate(labels.description(), 500), Math.max(0, labels.peopleCount()), flagged,
                        flagged ? truncate(labels.flagReason(), 300) : null, id);
                return null;
            });
            EventBundle b = EventBundle.byId(Params.asLong(m.get("event_id")));
            Map<String, Object> data = EventService.webhookData(b);
            data.put("media_uid", m.getStringValue("media_uid"));
            data.put("tags", tags);
            data.put("description", labels.description());
            data.put("flagged", flagged);
            data.put("held_for_review", hold);
            WebhookService.enqueue(b.tenantId(), WebhookEvent.MEDIA_TAGGED, data);
        } catch (UnauthorizedException | PermissionDeniedException e) {
            // configuration problem: don't burn retries on every upload
            String msg = "Anthropic API key rejected: " + e.getMessage();
            if (!msg.equals(lastConfigError)) System.err.println("[ai] " + msg);
            lastConfigError = msg;
            Db.exec("UPDATE like_media SET ai_error = ?, ai_next_attempt_at = NOW() + INTERVAL '15 minutes' WHERE id = ?", msg, id);
        } catch (Exception e) {
            boolean clientError = e instanceof AnthropicServiceException ase && ase.statusCode() >= 400 && ase.statusCode() < 500
                    && ase.statusCode() != 408 && ase.statusCode() != 409 && ase.statusCode() != 429;
            boolean giveUp = clientError || attempts >= 5;
            long delay = Math.min(3600, 30L * (1L << Math.min(attempts, 7)));
            Db.exec("UPDATE like_media SET ai_status = ?, ai_attempts = ?, ai_error = ?, ai_next_attempt_at = NOW() + (? || ' seconds')::interval WHERE id = ?",
                    giveUp ? "FAILED" : "PENDING", attempts, truncate(e.getClass().getSimpleName() + ": " + e.getMessage(), 1000), String.valueOf(delay), id);
            System.err.println("[ai] " + m.getStringValue("media_uid") + " attempt " + attempts + " failed: " + e.getMessage());
        }
    }

    /** 1024px JPEG of the upload (display copy, else thumbnail). */
    private static byte[] imageFor(FlexicoreHashMap m) throws Exception {
        for (String col : new String[]{"display_path", "thumbnail_path"}) {
            String rel = m.getStringValue(col);
            if (rel == null) continue;
            Path p = LocalStorage.resolve(rel);
            if (!Files.exists(p)) continue;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thumbnails.of(p.toFile()).size(1024, 1024).outputFormat("jpg").outputQuality(0.85).toOutputStream(out);
            return out.toByteArray();
        }
        return null;
    }

    static List<String> cleanTags(List<String> raw) {
        if (raw == null) return List.of();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String t : raw) {
            if (t == null) continue;
            String c = t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} &'-]", " ").replaceAll("\\s+", " ").trim();
            if (c.length() >= 2 && c.length() <= 40) out.add(c);
            if (out.size() == 8) break;
        }
        return List.copyOf(out);
    }

    private static String truncate(String s, int n) { return s == null ? null : s.length() > n ? s.substring(0, n) : s; }

    // ------------------------------------------------------------------ queueing
    /** Queue every untagged upload of an event (called when the host switches tagging on). */
    public static int queueEvent(long eventId) {
        return Db.exec("UPDATE like_media SET ai_status = 'PENDING', ai_attempts = 0, ai_next_attempt_at = NULL, ai_error = NULL " +
                "WHERE event_id = ? AND status = 'ACTIVE' AND ai_status IN ('NONE', 'FAILED')", eventId);
    }

    public static String lastConfigError() { return lastConfigError; }
}
