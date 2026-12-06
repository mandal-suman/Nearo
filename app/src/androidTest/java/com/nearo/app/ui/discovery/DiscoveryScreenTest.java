package com.nearo.app.ui.discovery;

import android.content.Context;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.Espresso;
import androidx.test.espresso.action.ViewActions;
import androidx.test.espresso.assertion.ViewAssertions;
import androidx.test.espresso.matcher.ViewMatchers;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.nearo.app.MainActivity;
import com.nearo.app.NearoApp;
import com.nearo.app.R;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class DiscoveryScreenTest {

    @Before
    public void setupCompletedOnboarding() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();
        app.getContainer().getDiscoveryManager().stopSession();
        app.getContainer().resetAllLocalData();
        app.getContainer().getSettingsStore().setDiscoverable(false);
        app.getContainer().getProfileRepository().saveProfile("Tester", 0, "Bio", true);
    }

    @Test
    public void discoveryScreen_showsTabsAndDiscoverabilityOffByDefault() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            Espresso.onView(ViewMatchers.withId(R.id.bottomNav))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
            Espresso.onView(ViewMatchers.withId(R.id.switchDiscoverable))
                    .check(ViewAssertions.matches(ViewMatchers.isNotChecked()));

            // Toggle discoverability on and verify label updates
            Espresso.onView(ViewMatchers.withId(R.id.switchDiscoverable))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.discovery_discoverable_on))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Navigate across bottom nav tabs
            Espresso.onView(ViewMatchers.withId(R.id.chatsFragment))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.chats_empty_title))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            Espresso.onView(ViewMatchers.withId(R.id.connectionsFragment))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.connections_empty_title))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Open Settings from top app bar
            Espresso.onView(ViewMatchers.withId(R.id.action_open_settings))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText("Tester"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
        }
    }
}
