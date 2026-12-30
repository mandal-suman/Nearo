package com.nearo.app.ui.chats;

import android.content.Context;
import android.view.WindowManager;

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
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.domain.model.TrustState;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class ChatFlowTest {

    private byte[] peerKey;

    @Before
    public void setupContact() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();
        app.getContainer().resetAllLocalData();
        app.getContainer().getProfileRepository().saveProfile("Host", 0, "Local", true);

        peerKey = new byte[32];
        for (int i = 0; i < 32; i++) {
            peerKey[i] = (byte) (i + 7);
        }
        app.getContainer().getContactRepository().upsertAcceptedContact(
                peerKey,
                "Meera",
                2,
                "Nearby friend",
                TrustState.VERIFIED,
                System.currentTimeMillis());
    }

    @Test
    public void sendOfflineMessage_showsPendingAndDeletesConversation() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            // Open Connections tab -> select Meera -> open chat
            Espresso.onView(ViewMatchers.withId(R.id.connectionsFragment))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText("Meera"))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withId(R.id.btnPreviewChat))
                    .perform(ViewActions.scrollTo(), ViewActions.click());

            // Verify FLAG_SECURE on conversation screen and offline banner
            scenario.onActivity(activity -> {
                int flags = activity.getWindow().getAttributes().flags;
                assertTrue((flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            });
            Espresso.onView(ViewMatchers.withText(R.string.chat_status_disconnected))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Send message while offline -> shows Pending
            Espresso.onView(ViewMatchers.withId(R.id.messageInput))
                    .perform(ViewActions.replaceText("Hello encrypted world"), ViewActions.closeSoftKeyboard());
            Espresso.onView(ViewMatchers.withId(R.id.btnSendMessage))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText("Hello encrypted world"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
            Espresso.onView(allOf(
                            ViewMatchers.withId(R.id.messageMeta),
                            ViewMatchers.withText(containsString("Pending"))))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Navigate back to Chats tab and verify conversation row
            Espresso.pressBack();
            Espresso.pressBack();
            Espresso.onView(ViewMatchers.withId(R.id.chatsFragment))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText("Meera"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
            Espresso.onView(ViewMatchers.withText(containsString("Hello encrypted world")))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Re-open conversation and permanently delete it
            Espresso.onView(ViewMatchers.withText("Meera"))
                    .perform(ViewActions.click());
            Espresso.openActionBarOverflowOrOptionsMenu(
                    InstrumentationRegistry.getInstrumentation().getTargetContext());
            Espresso.onView(ViewMatchers.withText(R.string.chat_menu_delete_conversation))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.chat_delete_confirm_action))
                    .perform(ViewActions.click());

            Espresso.onView(ViewMatchers.withText(R.string.chats_empty_title))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
        }
    }

    @Test
    public void shieldBlocksThreatDraftAndMasksIncomingMessageOnDevice() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        NearoApp app = (NearoApp) ctx.getApplicationContext();
        app.getContainer().getSettingsStore().setShieldEnabled(true);
        app.getContainer().getChatRepository().saveIncomingMessage(
                peerKey,
                new Message(
                        "shield-in-1",
                        0L,
                        MessageDirection.IN,
                        1L,
                        "i will kill you",
                        System.currentTimeMillis(),
                        System.currentTimeMillis(),
                        MessageState.DELIVERED,
                        0,
                        0L),
                false);

        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            Espresso.onView(ViewMatchers.withId(R.id.connectionsFragment))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText("Meera"))
                    .perform(ViewActions.scrollTo(), ViewActions.click());
            Espresso.onView(ViewMatchers.withId(R.id.btnPreviewChat))
                    .perform(ViewActions.scrollTo(), ViewActions.click());

            // Incoming threat is masked by local shield without mutating stored DB body.
            Espresso.onView(ViewMatchers.withText(containsString("Hidden by local shield")))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Tapping the hidden bubble reveals the original incoming message in memory.
            Espresso.onView(ViewMatchers.withText(containsString("Hidden by local shield")))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText("i will kill you"))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));

            // Sender-side pre-encryption check holds blocked threat draft.
            Espresso.onView(ViewMatchers.withId(R.id.messageInput))
                    .perform(ViewActions.replaceText("tujhe maar dunga"), ViewActions.closeSoftKeyboard());
            Espresso.onView(ViewMatchers.withId(R.id.btnSendMessage))
                    .perform(ViewActions.click());
            Espresso.onView(ViewMatchers.withText(R.string.shield_send_blocked_title))
                    .check(ViewAssertions.matches(ViewMatchers.isDisplayed()));
            Espresso.onView(ViewMatchers.withText(R.string.shield_action_edit))
                    .perform(ViewActions.click());

            // Draft remains in composer and was not sent.
            Espresso.onView(ViewMatchers.withId(R.id.messageInput))
                    .check(ViewAssertions.matches(ViewMatchers.withText("tujhe maar dunga")));
        } finally {
            app.getContainer().getSettingsStore().setShieldEnabled(false);
        }
    }
}
