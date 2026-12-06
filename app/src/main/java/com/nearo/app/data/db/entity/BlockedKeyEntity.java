package com.nearo.app.data.db.entity;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

/**
 * Room entity storing blocked peers' 32-byte X25519 static public keys.
 */
@Entity(tableName = "blocked_keys")
public class BlockedKeyEntity {

    @PrimaryKey
    @NonNull
    @ColumnInfo(name = "public_key", typeAffinity = ColumnInfo.BLOB)
    public byte[] publicKey;

    @ColumnInfo(name = "blocked_at")
    public long blockedAt;

    public BlockedKeyEntity(@NonNull byte[] publicKey, long blockedAt) {
        this.publicKey = publicKey;
        this.blockedAt = blockedAt;
    }
}
