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

/**
 * OneDrive (personal and business) via Microsoft Graph.
 * Azure portal: App registrations -> Web redirect URI, API permissions Files.ReadWrite + offline_access + User.Read.
 */
public final class OneDriveProvider extends CloudProvider {
    private static final String GRAPH = "https://graph.microsoft.com/v1.0";
    private static final String SCOPES = "offline_access Files.ReadWrite User.Read";

    @Override public StorageProvider code() { return StorageProvider.ONEDRIVE; }
    @Override public String displayName() { return "OneDrive"; }
    @Override public boolean enabled() { return AppConfig.onedriveEnabled && !AppConfig.onedriveClientId.isBlank(); }
    @Override protected String clientId() { return AppConfig.onedriveClientId; }
    @Override protected String clientSecret() { return AppConfig.onedriveClientSecret; }
    @Override protected String scope() { return SCOPES; }

    @Override
    protected String tokenUrl() {
        return "https://login.microsoftonline.com/" + AppConfig.onedriveAuthority + "/oauth2/v2.0/token";
    }

    @Override
    public String authorizeUrl(String state) {
        return "https://login.microsoftonline.com/" + AppConfig.onedriveAuthority + "/oauth2/v2.0/authorize?client_id="
                + enc(clientId()) + "&response_type=code&response_mode=query&redirect_uri=" + enc(redirectUri())
                + "&scope=" + enc(SCOPES) + "&state=" + enc(state);
    }

    @Override
    protected String fetchAccountLabel(String token) throws Exception {
        FlexicoreHashMap me = expectJson(send(HttpRequest.newBuilder(URI.create(GRAPH + "/me"))
                .header("Authorization", "Bearer " + token).GET().build()), "Graph /me");
        return me.getStringValueOrIfNull("mail", me.getStringValueOrIfNull("userPrincipalName", "OneDrive"));
    }

    @Override
    public String upload(CloudCredentials cred, String folder, String fileName, String mime, Path file) throws Exception {
        String token = accessToken(cred);
        String itemPath = encPath(AppConfig.cloudRootFolder) + "/" + encPath(folder) + "/" + encPath(fileName);
        String body = "{\"item\":{\"@microsoft.graph.conflictBehavior\":\"rename\"}}";
        FlexicoreHashMap session = expectJson(send(HttpRequest.newBuilder(
                        URI.create(GRAPH + "/me/drive/root:/" + itemPath + ":/createUploadSession"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build()), "OneDrive upload session");
        String uploadUrl = session.getStringValue("uploadUrl");
        long total = Files.size(file);

        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            long offset = 0;
            while (offset < total) {
                int len = (int) Math.min(UPLOAD_CHUNK, total - offset);
                byte[] chunk = readChunk(ch, offset, len);
                // the pre-authenticated uploadUrl must NOT receive the Authorization header
                HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(uploadUrl))
                        .timeout(Duration.ofMinutes(5))
                        .header("Content-Range", "bytes " + offset + "-" + (offset + len - 1) + "/" + total)
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(chunk)).build());
                if (r.statusCode() == 200 || r.statusCode() == 201) return Utils.toHashMap(r.body()).getStringValue("id");
                if (r.statusCode() != 202) throw new IOException("OneDrive chunk failed (" + r.statusCode() + "): " + truncate(r.body()));
                offset += len;
            }
        }
        throw new IOException("OneDrive upload finished without an item id");
    }

    @Override
    public RemoteStream download(CloudCredentials cred, String ref, String range) throws Exception {
        HttpResponse<String> redirect = send(HttpRequest.newBuilder(URI.create(GRAPH + "/me/drive/items/" + encPath(ref) + "/content"))
                .header("Authorization", "Bearer " + accessToken(cred)).GET().build());
        String location = redirect.headers().firstValue("Location").orElse(null);
        if (redirect.statusCode() != 302 || location == null) {
            throw new IOException("OneDrive download failed (" + redirect.statusCode() + "): " + truncate(redirect.body()));
        }
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(location)).GET();
        if (range != null) b.header("Range", range);
        return toRemote(sendStream(b.build()));
    }

    @Override
    public void delete(CloudCredentials cred, String ref) throws Exception {
        HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(GRAPH + "/me/drive/items/" + encPath(ref)))
                .header("Authorization", "Bearer " + accessToken(cred)).DELETE().build());
        if (r.statusCode() >= 300 && r.statusCode() != 404) throw new IOException("OneDrive delete failed: " + r.statusCode());
    }
}
