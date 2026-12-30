package com.nearo.app.ui.settings;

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
import com.nearo.app.domain.model.TrustState;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class SettingsFlowTest {

    private byte[] originalIdentityPub;

    @Before
    public void setupData() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();
        app.getContainer().resetAllLocalData();
        app.getContainer().getProfileRepository().saveProfile("Host", 0, "Original bio", true);
        originalIdentityPub = app.getContainer().getProfileRepository()
                .getOrCreatePublicKey().requireValue();

        byte[] peerKey = new byte[32];
        Arrays.fill(peerKey, (byte) 0x2A);
        app.getContainer().getContactRepository().upsertAcceptedContact(
                peerKey, "Kiran", 1, "Peer", TrustState.UNVERIFIED, System.currentTimeMillis());
    }

    @Test
    public void editProfile_changeTimeout_andDeleteAllDataWipesAndResetsToOnboarding() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();

        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            Espresso.onView(ViewMatchers.withId(R.id.action_open_settings))
                    .perform(ViewActions.click());

            Espresso.onView(ViewMatchers.withText("Host"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Edit profile
            Espresso.onView(ViewMatchers.withId(R.id.rowEditProfile))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withId(R.id.displayNameInput))
                    .perform(ViewActions.scrollTo(), ViewActions.replaceText("Asha"), ViewActions.closeSoftKeyboard());
            Espresso.onView(ViewMatchers.withId(R.id.bioInput))
                    .perform(ViewActions.scrollTo(), ViewActions.replaceText("Updated bio"), ViewActions.closeSoftKeyboard());
            Espresso.onView(ViewMatchers.withId(R.id.btnSaveProfile))
                    .perform(ViewActions.scrollTo(), ViewActions.click());

            Espresso.onView(ViewMatchers.withText("Asha"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
            Espresso.onView(ViewMatchers.withText("Updated bio"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Change session timeout
            Espresso.onView(ViewMatchers.withId(R.id.rowSessionTimeout))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.settings_timeout_option_15))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText("15 minutes"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Delete all local data -> wipes DB/keys/prefs and returns to OnboardingWelcome
            Espresso.onView(ViewMatchers.withId(R.id.settingsScrollView))
                    .perform(ViewActions.swipeUp());
            Espresso.onView(ViewMatchers.withId(R.id.rowDeleteAllData))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.action_delete_all_data))
                    .perform(ViewActions.click());

            Espresso.onView(ViewMatchers.withId(R.id.btnGetStarted))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            assertFalse(app.getContainer().getProfileRepository().getProfile().isOnboardingCompleted());
            byte[] newIdentityPub = app.getContainer().getProfileRepository()
                    .getOrCreatePublicKey().requireValue();
            assertFalse(Arrays.equals(originalIdentityPub, newIdentityPub));
            assertTrue(app.getContainer().getSettingsStore().getSessionTimeoutMinutes() == 10);
        }
    }

    @Test
    public void shieldToggleAndEditionLanRowVisibilityWorkOnDevice() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();
        boolean expectsLanRow = app.getContainer().getEditionTransportHooks().isLanSupported();

        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            Espresso.onView(ViewMatchers.withId(R.id.action_open_settings))
                    .perform(ViewActions.click());

            // LAN row MUST be hidden in bleOnly and visible (off by default) in connected.
            Espresso.onView(ViewMatchers.withId(R.id.rowLanDiscovery))
                    .check(ViewAssertions.matches(
                            expectsLanRow
                                    ? ViewMatchers.withEffectiveVisibility(ViewMatchers.Visibility.VISIBLE)
                                    : ViewMatchers.withEffectiveVisibility(ViewMatchers.Visibility.GONE)));

            // Nearo Shield starts off, with profanity sub-row hidden.
            Espresso.onView(ViewMatchers.withId(R.id.switchShieldEnabled))
                    .perform(ViewActions.scrollTo())
                    .check(ViewAssertions.matches(ViewMatchers.isNotChecked()));
            Espresso.onView(ViewMatchers.withId(R.id.rowShieldProfanity))
                    .check(ViewAssertions.matches(
                            ViewMatchers.withEffectiveVisibility(ViewMatchers.Visibility.GONE)));

            // Enabling Shield persists preference and reveals independent profanity control.
            Espresso.onView(ViewMatchers.withId(R.id.switchShieldEnabled))
                    .perform(ViewActions.click());
            assertTrue(app.getContainer().getSettingsStore().isShieldEnabled());
            Espresso.onView(ViewMatchers.withId(R.id.rowShieldProfanity))
                    .perform(ViewActions.scrollTo())
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Turning Shield off hides profanity control again.
            Espresso.onView(ViewMatchers.withId(R.id.switchShieldEnabled))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            assertFalse(app.getContainer().getSettingsStore().isShieldEnabled());
            Espresso.onView(ViewMatchers.withId(R.id.rowShieldProfanity))
                    .check(ViewAssertions.matches(
                            ViewMatchers.withEffectiveVisibility(ViewMatchers.Visibility.GONE)));

            // Device key protection evaluates off main thread and opens advisory details dialog.
            android.os.SystemClock.sleep(300);
            Espresso.onView(ViewMatchers.withId(R.id.settingsKeySecurityValue))
                    .perform(ViewActions.scrollTo())
                    .check(ViewAssertions.matches(org.hamcrest.Matchers.not(
                            ViewMatchers.withText(R.string.settings_device_security_checking))));
            Espresso.onView(ViewMatchers.withId(R.id.rowDeviceSecurity))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.action_close))
                    .perform(ViewActions.click());
        }
    }
}
