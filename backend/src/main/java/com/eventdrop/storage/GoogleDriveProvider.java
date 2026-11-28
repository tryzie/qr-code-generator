package com.eventdrop.storage;

import com.eventdrop.config.AppConfig;
import com.eventdrop.constants.AppConstants.StorageProvider;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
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
import java.util.List;
import java.util.Map;

/**
 * Google Drive v3 via REST. Scope drive.file: the app only sees files/folders it created.
 * Console: create an OAuth "Web application" client, add the redirect URI, enable the Drive API.
 */
public final class GoogleDriveProvider extends CloudProvider {
    private static final String API = "https://www.googleapis.com/drive/v3";
    private static final String UPLOAD_API = "https://www.googleapis.com/upload/drive/v3";
    private static final String FOLDER_MIME = "application/vnd.google-apps.folder";

    @Override public StorageProvider code() { return StorageProvider.GOOGLE_DRIVE; }
    @Override public String displayName() { return "Google Drive"; }
    @Override public boolean enabled() { return AppConfig.googleEnabled && !AppConfig.googleClientId.isBlank(); }
    @Override protected String clientId() { return AppConfig.googleClientId; }
    @Override protected String clientSecret() { return AppConfig.googleClientSecret; }
    @Override protected String tokenUrl() { return "https://oauth2.googleapis.com/token"; }
    @Override protected String scope() { return null; }

    @Override
    public String authorizeUrl(String state) {
        return "https://accounts.google.com/o/oauth2/v2/auth?client_id=" + enc(clientId())
                + "&redirect_uri=" + enc(redirectUri())
                + "&response_type=code&access_type=offline&prompt=consent&include_granted_scopes=true"
                + "&scope=" + enc("https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/userinfo.email")
                + "&state=" + enc(state);
    }

    @Override
    protected String fetchAccountLabel(String token) throws Exception {
        FlexicoreHashMap about = expectJson(send(HttpRequest.newBuilder(URI.create(API + "/about?fields=user"))
                .header("Authorization", "Bearer " + token).GET().build()), "Drive about");
        FlexicoreHashMap user = about.getFlexicoreHashMap("user");
        return user == null ? "Google Drive" : user.getStringValueOrIfNull("emailAddress", user.getStringValue("displayName"));
    }

    @Override
    public String upload(CloudCredentials cred, String folder, String fileName, String mime, Path file) throws Exception {
        String token = accessToken(cred);
        String rootId = ensureFolder(cred, token, AppConfig.cloudRootFolder, null);
        String folderId = ensureFolder(cred, token, folder, rootId);
        long total = Files.size(file);

        String meta = Utils.toJsonString(Map.of("name", fileName, "parents", List.of(folderId)));
        HttpResponse<String> init = send(HttpRequest.newBuilder(URI.create(UPLOAD_API + "/files?uploadType=resumable&fields=id"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("X-Upload-Content-Type", mime)
                .header("X-Upload-Content-Length", String.valueOf(total))
                .POST(HttpRequest.BodyPublishers.ofString(meta)).build());
        if (init.statusCode() >= 300) throw new IOException("Drive upload init failed (" + init.statusCode() + "): " + truncate(init.body()));
        String session = init.headers().firstValue("Location").orElseThrow(() -> new IOException("No upload session URL"));

        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            long offset = 0;
            while (true) {
                int len = (int) Math.min(UPLOAD_CHUNK, total - offset);
                byte[] chunk = readChunk(ch, offset, len);
                HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(session))
                        .timeout(Duration.ofMinutes(5))
                        .header("Content-Range", "bytes " + offset + "-" + (offset + len - 1) + "/" + total)
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(chunk)).build());
                if (r.statusCode() == 200 || r.statusCode() == 201) return Utils.toHashMap(r.body()).getStringValue("id");
                if (r.statusCode() != 308) throw new IOException("Drive chunk failed (" + r.statusCode() + "): " + truncate(r.body()));
                // 308: Range header tells us what Google has
                String range = r.headers().firstValue("Range").orElse(null);
                offset = range == null ? 0 : Long.parseLong(range.substring(range.indexOf('-') + 1)) + 1;
            }
        }
    }

    private String ensureFolder(CloudCredentials cred, String token, String name, String parentId) throws Exception {
        String cacheKey = "folder:" + (parentId == null ? "" : parentId) + "/" + name;
        String cached = cred.data().getStringValue(cacheKey);
        if (cached != null) return cached;

        String q = "name = '" + name.replace("\\", "\\\\").replace("'", "\\'") + "' and mimeType = '" + FOLDER_MIME
                + "' and trashed = false" + (parentId == null ? " and 'root' in parents" : " and '" + parentId + "' in parents");
        FlexicoreHashMap found = expectJson(send(HttpRequest.newBuilder(URI.create(API + "/files?fields=files(id)&q=" + enc(q)))
                .header("Authorization", "Bearer " + token).GET().build()), "Drive folder lookup");
        FlexicoreArrayList files = found.getFlexicoreArrayList("files");
        String id;
        if (files != null && !files.isEmpty()) {
            id = files.get(0).getStringValue("id");
        } else {
            FlexicoreHashMap body = new FlexicoreHashMap().putValue("name", name).putValue("mimeType", FOLDER_MIME);
            if (parentId != null) body.put("parents", List.of(parentId));
            id = expectJson(send(HttpRequest.newBuilder(URI.create(API + "/files?fields=id"))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.toJsonString(body))).build()), "Drive folder create")
                    .getStringValue("id");
        }
        synchronized (cred.lock()) {
            cred.data().put(cacheKey, id);
            cred.save();
        }
        return id;
    }

    @Override
    public RemoteStream download(CloudCredentials cred, String ref, String range) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + "/files/" + encPath(ref) + "?alt=media"))
                .header("Authorization", "Bearer " + accessToken(cred)).GET();
        if (range != null) b.header("Range", range);
        return toRemote(sendStream(b.build()));
    }

    @Override
    public void delete(CloudCredentials cred, String ref) throws Exception {
        HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(API + "/files/" + encPath(ref)))
                .header("Authorization", "Bearer " + accessToken(cred)).DELETE().build());
        if (r.statusCode() >= 300 && r.statusCode() != 404) throw new IOException("Drive delete failed: " + r.statusCode());
    }
}
