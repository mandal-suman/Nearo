package com.nearo.app.data.db.entity;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

import com.nearo.app.domain.model.TrustState;

/**
 * Room entity for accepted contacts. Never stores private keys.
 */
@Entity(
        tableName = "contacts",
        indices = {@Index(value = {"public_key"}, unique = true)}
)
public class ContactEntity {

    @PrimaryKey(autoGenerate = true)
    public long id;

    @NonNull
    @ColumnInfo(name = "public_key", typeAffinity = ColumnInfo.BLOB)
    public byte[] publicKey;

    @NonNull
    @ColumnInfo(name = "fingerprint")
    public String fingerprint;

    @NonNull
    @ColumnInfo(name = "display_name")
    public String displayName;

    @ColumnInfo(name = "avatar_id")
    public int avatarId;

    @NonNull
    @ColumnInfo(name = "bio")
    public String bio;

    @NonNull
    @ColumnInfo(name = "trust_state")
    public TrustState trustState;

    @ColumnInfo(name = "is_blocked")
    public boolean isBlocked;

    @ColumnInfo(name = "created_at")
    public long createdAt;

    @ColumnInfo(name = "last_connected_at")
    public long lastConnectedAt;

    public ContactEntity(
            @NonNull byte[] publicKey,
            @NonNull String fingerprint,
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            @NonNull TrustState trustState,
            boolean isBlocked,
            long createdAt,
            long lastConnectedAt) {
        this.publicKey = publicKey;
        this.fingerprint = fingerprint;
        this.displayName = displayName;
        this.avatarId = avatarId;
        this.bio = bio;
        this.trustState = trustState;
        this.isBlocked = isBlocked;
        this.createdAt = createdAt;
        this.lastConnectedAt = lastConnectedAt;
    }
}
