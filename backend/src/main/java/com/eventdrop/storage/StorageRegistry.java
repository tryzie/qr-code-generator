package com.eventdrop.storage;

import com.eventdrop.constants.AppConstants.StorageProvider;
import com.eventdrop.http.ApiException;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Cloud providers available to hosts. iCloud is intentionally absent: Apple offers no public API that lets a
 * third-party server write into a user's iCloud Drive. iPhone users can pick Google Drive/OneDrive/Dropbox,
 * or download the ZIP from the dashboard into iCloud.
 */
public final class StorageRegistry {
    private static final Map<StorageProvider, CloudProvider> PROVIDERS = new EnumMap<>(StorageProvider.class);

    static {
        for (CloudProvider p : List.of(new GoogleDriveProvider(), new OneDriveProvider(), new DropboxProvider())) {
            PROVIDERS.put(p.code(), p);
        }
    }

    private StorageRegistry() {}

    public static CloudProvider get(String code) {
        StorageProvider sp;
        try { sp = StorageProvider.valueOf(code.toUpperCase()); }
        catch (Exception e) { throw ApiException.badRequest("Unknown storage provider " + code); }
        CloudProvider p = PROVIDERS.get(sp);
        if (p == null) throw ApiException.badRequest(code + " is not a cloud provider");
        return p;
    }

    public static List<CloudProvider> all() { return List.copyOf(PROVIDERS.values()); }
}
