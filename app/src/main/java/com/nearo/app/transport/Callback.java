package com.nearo.app.transport;

import androidx.annotation.NonNull;

import com.nearo.app.util.Outcome;

/**
 * Callback for asynchronous transport operations.
 *
 * @param <T> operation result type
 */
public interface Callback<T> {
    void onResult(@NonNull Outcome<T> outcome);
}
