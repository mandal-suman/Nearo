package com.nearo.app.data.db.dao;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import com.nearo.app.data.db.entity.ContactEntity;
import com.nearo.app.domain.model.TrustState;

import java.util.List;

@Dao
public interface ContactDao {

    @Query("SELECT * FROM contacts WHERE is_blocked = 0 ORDER BY last_connected_at DESC, created_at DESC")
    @NonNull
    LiveData<List<ContactEntity>> observeActiveContacts();

    @Query("SELECT * FROM contacts ORDER BY last_connected_at DESC, created_at DESC")
    @NonNull
    List<ContactEntity> getAllSync();

    @Query("SELECT * FROM contacts WHERE id = :id LIMIT 1")
    @Nullable
    ContactEntity findById(long id);

    @Query("SELECT * FROM contacts WHERE public_key = :publicKey LIMIT 1")
    @Nullable
    ContactEntity findByPublicKey(@NonNull byte[] publicKey);

    @Insert(onConflict = OnConflictStrategy.ABORT)
    long insert(@NonNull ContactEntity contact);

    @Update
    void update(@NonNull ContactEntity contact);

    @Query("UPDATE contacts SET trust_state = :trustState WHERE id = :contactId")
    void updateTrustState(long contactId, @NonNull TrustState trustState);

    @Query("UPDATE contacts SET is_blocked = :blocked WHERE id = :contactId")
    void setBlocked(long contactId, boolean blocked);

    @Query("DELETE FROM contacts WHERE id = :contactId")
    void deleteById(long contactId);

    @Query("DELETE FROM contacts")
    void deleteAll();
}
