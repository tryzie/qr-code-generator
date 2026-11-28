package com.eventdrop.storage;

import com.eventdrop.config.AESUtils;
import com.eventdrop.db.Db;
import com.eventdrop.utils.Utils;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Decrypted credentials of one like_storage_connections row. Persists automatically when tokens are refreshed
 * (OneDrive rotates refresh tokens, so they must be saved every time).
 */
public final class CloudCredentials {
    private static final ConcurrentHashMap<Long, Object> LOCKS = new ConcurrentHashMap<>();

    private final long connectionId;
    private final FlexicoreHashMap data;

    public CloudCredentials(long connectionId, FlexicoreHashMap data) {
        this.connectionId = connectionId;
        this.data = data;
    }

    public static CloudCredentials load(long connectionId) {
        FlexicoreHashMap row = Db.one("SELECT credentials_enc FROM like_storage_connections WHERE id = ?", connectionId);
        if (row == null) throw new IllegalStateException("Storage connection " + connectionId + " not found");
        return new CloudCredentials(connectionId, Utils.toHashMap(AESUtils.decrypt(row.getStringValue("credentials_enc"))));
    }

    public static String encrypt(FlexicoreHashMap data) { return AESUtils.encrypt(Utils.toJsonString(data)); }

    public long connectionId() { return connectionId; }
    public FlexicoreHashMap data() { return data; }
    public Object lock() { return LOCKS.computeIfAbsent(connectionId, k -> new Object()); }

    public void save() {
        Db.exec("UPDATE like_storage_connections SET credentials_enc = ? WHERE id = ?", encrypt(data), connectionId);
    }
}
