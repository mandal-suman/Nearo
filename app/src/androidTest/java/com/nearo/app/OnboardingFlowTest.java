package com.nearo.app;

import android.content.Context;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.Espresso;
import androidx.test.espresso.action.ViewActions;
import androidx.test.espresso.assertion.ViewAssertions;
import androidx.test.espresso.matcher.ViewMatchers;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.nearo.app.transport.ble.BleCapabilityChecker;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class OnboardingFlowTest {

    @Before
    public void resetLocalData() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();
        app.getContainer().getProfileRepository().deleteAllLocalData();
    }

    @Test
    public void welcomeToProfileSetup_validatesEmptyNameAndSavesProfile() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            Espresso.onView(ViewMatchers.withId(R.id.btnGetStarted))
                    .perform(ViewActions.scrollTo(), ViewActions.click());

            // Empty display name shows validation error.
            Espresso.onView(ViewMatchers.withId(R.id.btnSaveProfile))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.profile_error_name_required))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Enter valid name & bio and advance past ProfileSetup.
            Espresso.onView(ViewMatchers.withId(R.id.displayNameInput))
                    .perform(ViewActions.scrollTo(), ViewActions.replaceText("Asha"));
            Espresso.onView(ViewMatchers.withId(R.id.bioInput))
                    .perform(ViewActions.scrollTo(), ViewActions.replaceText("Testing locally"));
            Espresso.onView(ViewMatchers.withId(R.id.avatar2))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withId(R.id.btnSaveProfile))
                    .perform(ViewActions.scrollTo(), ViewActions.click());

            int expectedNextViewId;
            if (!BleCapabilityChecker.hasBlePermissions(ctx)) {
                expectedNextViewId = R.id.btnPrimaryPermissionAction;
            } else if (BleCapabilityChecker.check(ctx) == BleCapabilityChecker.Status.READY) {
                expectedNextViewId = R.id.bottomNav;
            } else {
                expectedNextViewId = R.id.btnBtPrimary;
            }
            Espresso.onView(ViewMatchers.withId(expectedNextViewId))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
        }
    }
}
