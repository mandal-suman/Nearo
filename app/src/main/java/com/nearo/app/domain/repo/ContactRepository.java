package com.nearo.app.domain.repo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import com.nearo.app.domain.model.BlockedKey;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.messaging.session.ContactStore;

import java.util.List;

/**
 * Repository exposing contacts and blocked keys to UI and session layers.
 */
public interface ContactRepository extends ContactStore {

    @NonNull
    LiveData<List<Contact>> observeActiveContacts();

    @NonNull
    LiveData<List<BlockedKey>> observeBlockedKeys();

    @Nullable
    Contact findById(long contactId);

    void refreshFromDatabase();
}
