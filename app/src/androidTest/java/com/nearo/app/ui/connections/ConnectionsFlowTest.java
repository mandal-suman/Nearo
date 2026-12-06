package com.nearo.app.ui.connections;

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
public class ConnectionsFlowTest {

    @Before
    public void setupCompletedProfile() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();
        app.getContainer().getProfileRepository().saveProfile("Asha", 1, "Nearby", true);
    }

    @Test
    public void connectionsTab_opensQrShowScreenWithSafetyNumber() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            Espresso.onView(ViewMatchers.withId(R.id.connectionsFragment))
                    .perform(ViewActions.click());

            Espresso.onView(ViewMatchers.withId(R.id.btnShowMyQr))
                    .perform(ViewActions.click());

            Espresso.onView(ViewMatchers.withId(R.id.qrBitmapView))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
            Espresso.onView(ViewMatchers.withId(R.id.qrSafetyNumber))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
        }
    }
}
