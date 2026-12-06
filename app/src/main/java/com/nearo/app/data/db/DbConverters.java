package com.nearo.app.data.db;

import androidx.annotation.NonNull;
import androidx.room.TypeConverter;

import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.domain.model.TrustState;

/**
 * Room type converters for domain enums.
 */
public final class DbConverters {

    private DbConverters() {
    }

    @TypeConverter
    @NonNull
    public static String fromTrustState(@NonNull TrustState state) {
        return state.name();
    }

    @TypeConverter
    @NonNull
    public static TrustState toTrustState(@NonNull String raw) {
        return TrustState.valueOf(raw);
    }

    @TypeConverter
    @NonNull
    public static String fromDirection(@NonNull MessageDirection direction) {
        return direction.name();
    }

    @TypeConverter
    @NonNull
    public static MessageDirection toDirection(@NonNull String raw) {
        return MessageDirection.valueOf(raw);
    }

    @TypeConverter
    @NonNull
    public static String fromMessageState(@NonNull MessageState state) {
        return state.name();
    }

    @TypeConverter
    @NonNull
    public static MessageState toMessageState(@NonNull String raw) {
        return MessageState.valueOf(raw);
    }
}
