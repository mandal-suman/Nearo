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

    @Test
    public void campusModeAndTemporaryRoomLifecycleWorkOnDevice() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            Espresso.onView(ViewMatchers.withId(R.id.campusModeSubtitle))
                    .check(ViewAssertions.matches(ViewMatchers.withText(R.string.campus_mode_subtitle_off)));
            Espresso.onView(ViewMatchers.withId(R.id.btnLocalRooms))
                    .check(ViewAssertions.matches(ViewMatchers.withText("Rooms (0)")));

            // Create a temporary local room via dialog
            Espresso.onView(ViewMatchers.withId(R.id.btnLocalRooms))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.rooms_action_create))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withHint(R.string.rooms_create_hint))
                    .perform(ViewActions.replaceText("Study Lab"), ViewActions.closeSoftKeyboard());
            Espresso.onView(ViewMatchers.withText(R.string.rooms_action_create))
                    .perform(ViewActions.click());

            // Verify count updates to Rooms (1)
            Espresso.onView(ViewMatchers.withId(R.id.btnLocalRooms))
                    .check(ViewAssertions.matches(ViewMatchers.withText("Rooms (1)")));

            // Start Campus Mode (30 minutes)
            Espresso.onView(ViewMatchers.withId(R.id.campusModeToggleArea))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.campus_mode_duration_30))
                    .perform(ViewActions.click());
            // Allow dialog dim-layer fade animation to finish on Android 17 before next tap.
            android.os.SystemClock.sleep(500);
            Espresso.onView(ViewMatchers.withId(R.id.campusModeSubtitle))
                    .check(ViewAssertions.matches(ViewMatchers.withText(
                            org.hamcrest.Matchers.startsWith("Active"))));
            Espresso.onView(ViewMatchers.withId(R.id.campusModeToggleArea))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.campus_mode_action_stop))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withId(R.id.campusModeSubtitle))
                    .check(ViewAssertions.matches(ViewMatchers.withText(R.string.campus_mode_subtitle_off)));
        }
    }
}
