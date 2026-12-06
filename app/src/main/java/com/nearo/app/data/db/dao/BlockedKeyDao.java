package com.nearo.app.data.db.dao;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.nearo.app.data.db.entity.BlockedKeyEntity;

import java.util.List;

@Dao
public interface BlockedKeyDao {

    @Query("SELECT * FROM blocked_keys ORDER BY blocked_at DESC")
    @NonNull
    LiveData<List<BlockedKeyEntity>> observeAll();

    @Query("SELECT * FROM blocked_keys ORDER BY blocked_at DESC")
    @NonNull
    List<BlockedKeyEntity> getAllSync();

    @Query("SELECT COUNT(*) > 0 FROM blocked_keys WHERE public_key = :publicKey")
    boolean isBlocked(@NonNull byte[] publicKey);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(@NonNull BlockedKeyEntity blockedKey);

    @Query("DELETE FROM blocked_keys WHERE public_key = :publicKey")
    void deleteByPublicKey(@NonNull byte[] publicKey);

    @Query("DELETE FROM blocked_keys")
    void deleteAll();
}
