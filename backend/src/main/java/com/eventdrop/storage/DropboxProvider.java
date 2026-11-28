package com.eventdrop.storage;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.StorageProvider;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Map;

/**
 * Dropbox API v2. Create an app at dropbox.com/developers ("App folder" access is enough),
 * scopes files.content.write, files.content.read, account_info.read.
 */
public final class DropboxProvider extends CloudProvider {
    private static final String API = "https://api.dropboxapi.com/2";
    private static final String CONTENT = "https://content.dropboxapi.com/2";

    @Override public StorageProvider code() { return StorageProvider.DROPBOX; }
    @Override public String displayName() { return "Dropbox"; }
    @Override public boolean enabled() { return AppConfig.dropboxEnabled && !AppConfig.dropboxClientId.isBlank(); }
    @Override protected String clientId() { return AppConfig.dropboxClientId; }
    @Override protected String clientSecret() { return AppConfig.dropboxClientSecret; }
    @Override protected String tokenUrl() { return "https://api.dropboxapi.com/oauth2/token"; }
    @Override protected String scope() { return null; }

    @Override
    public String authorizeUrl(String state) {
        return "https://www.dropbox.com/oauth2/authorize?client_id=" + enc(clientId())
                + "&response_type=code&token_access_type=offline&redirect_uri=" + enc(redirectUri())
                + "&state=" + enc(state);
    }

    @Override
    protected String fetchAccountLabel(String token) throws Exception {
        FlexicoreHashMap acc = expectJson(send(HttpRequest.newBuilder(URI.create(API + "/users/get_current_account"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("null")).build()), "Dropbox account");
        return acc.getStringValueOrIfNull("email", "Dropbox");
    }

    @Override
    public String upload(CloudCredentials cred, String folder, String fileName, String mime, Path file) throws Exception {
        String token = accessToken(cred);
        long total = Files.size(file);
        String path = "/" + AppConfig.cloudRootFolder + "/" + folder + "/" + fileName;

        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            int firstLen = (int) Math.min(UPLOAD_CHUNK, total);
            String sessionId = expectJson(content(token, "/files/upload_session/start",
                    Map.of("close", false), readChunk(ch, 0, firstLen)), "Dropbox session start").getStringValue("session_id");
            long offset = firstLen;
            while (offset < total) {
                int len = (int) Math.min(UPLOAD_CHUNK, total - offset);
                HttpResponse<String> r = content(token, "/files/upload_session/append_v2",
                        Map.of("cursor", Map.of("session_id", sessionId, "offset", offset), "close", false),
                        readChunk(ch, offset, len));
                if (r.statusCode() >= 300) throw new IOException("Dropbox append failed (" + r.statusCode() + "): " + truncate(r.body()));
                offset += len;
            }
            FlexicoreHashMap meta = expectJson(content(token, "/files/upload_session/finish",
                    Map.of("cursor", Map.of("session_id", sessionId, "offset", total),
                            "commit", Map.of("path", path, "mode", "add", "autorename", true, "mute", true)),
                    new byte[0]), "Dropbox finish");
            return meta.getStringValue("id");
        }
    }

    private HttpResponse<String> content(String token, String endpoint, Object arg, byte[] data) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(CONTENT + endpoint))
                .timeout(Duration.ofMinutes(5))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/octet-stream")
                .header("Dropbox-API-Arg", asciiJson(arg))
                .POST(HttpRequest.BodyPublishers.ofByteArray(data)).build());
    }

    /** Dropbox-API-Arg must be ASCII; escape everything else as \\uXXXX. */
    private static String asciiJson(Object o) {
        String json = Utils.toJsonString(o);
        StringBuilder sb = new StringBuilder(json.length());
        for (char c : json.toCharArray()) {
            if (c < 0x7f) sb.append(c);
            else sb.append(String.format("\\u%04x", (int) c));
        }
        return sb.toString();
    }

    @Override
    public RemoteStream download(CloudCredentials cred, String ref, String range) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(CONTENT + "/files/download"))
                .header("Authorization", "Bearer " + accessToken(cred))
                .header("Dropbox-API-Arg", asciiJson(Map.of("path", ref)))
                .POST(HttpRequest.BodyPublishers.noBody());
        if (range != null) b.header("Range", range);
        return toRemote(sendStream(b.build()));
    }

    @Override
    public void delete(CloudCredentials cred, String ref) throws Exception {
        HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(API + "/files/delete_v2"))
                .header("Authorization", "Bearer " + accessToken(cred))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Utils.toJsonString(Map.of("path", ref)))).build());
        if (r.statusCode() >= 300 && !r.body().contains("not_found")) throw new IOException("Dropbox delete failed: " + truncate(r.body()));
    }
}
