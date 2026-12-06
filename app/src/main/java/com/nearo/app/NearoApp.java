package com.nearo.app;

import android.app.Application;

import androidx.annotation.NonNull;

/**
 * Application entry point owning the process-wide {@link AppContainer}.
 */
public class NearoApp extends Application {

    private AppContainer container;

    @Override
    public void onCreate() {
        super.onCreate();
        container = new AppContainer(this);
    }

    /**
     * Returns the singleton {@link AppContainer} initialized during {@link #onCreate()}.
     */
    @NonNull
    public AppContainer getContainer() {
        if (container == null) {
            throw new IllegalStateException("NearoApp has not been created yet");
        }
        return container;
    }
}
