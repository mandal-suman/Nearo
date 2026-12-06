package com.nearo.app;

import android.app.Application;

import androidx.annotation.NonNull;

import com.nearo.app.util.Clock;
import com.nearo.app.util.Executors;
import com.nearo.app.util.SystemClock;

import java.util.Objects;

/**
 * Manual dependency injection container holding application-scoped singletons.
 * Only holds the {@link Application} context (never an Activity or View) to prevent leaks.
 */
public final class AppContainer {

    @NonNull
    private final Application application;
    @NonNull
    private final Executors executors;
    @NonNull
    private final Clock clock;

    public AppContainer(@NonNull Application application) {
        this.application = Objects.requireNonNull(application, "application must not be null");
        this.executors = new Executors();
        this.clock = new SystemClock();
    }

    @NonNull
    public Application getApplication() {
        return application;
    }

    @NonNull
    public Executors getExecutors() {
        return executors;
    }

    @NonNull
    public Clock getClock() {
        return clock;
    }
}
