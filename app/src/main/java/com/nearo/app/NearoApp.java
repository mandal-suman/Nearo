package com.nearo.app;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;

import com.nearo.app.data.prefs.LocalSettingsStore;

/**
 * Application entry point owning the process-wide {@link AppContainer}.
 */
public class NearoApp extends Application {

    private AppContainer container;

    @Override
    public void onCreate() {
        super.onCreate();
        container = new AppContainer(this);
        AppCompatDelegate.setDefaultNightMode(
                LocalSettingsStore.toNightMode(container.getSettingsStore().getThemeMode()));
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
