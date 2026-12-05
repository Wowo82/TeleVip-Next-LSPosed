package com.magiii.televipnext.settings.ui;

import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WelcomeGateTest {

    @Test
    public void resolveContinueAction_joinsOnlyWhenOptedInAndNotYetMember() {
        assertEquals(
                WelcomeGate.ContinueAction.JOIN_AND_UNLOCK,
                WelcomeGate.resolveContinueAction(true, false));
        assertEquals(
                WelcomeGate.ContinueAction.UNLOCK_IMMEDIATELY,
                WelcomeGate.resolveContinueAction(false, false));
        assertEquals(
                WelcomeGate.ContinueAction.UNLOCK_IMMEDIATELY,
                WelcomeGate.resolveContinueAction(true, true));
        assertEquals(
                WelcomeGate.ContinueAction.UNLOCK_IMMEDIATELY,
                WelcomeGate.resolveContinueAction(false, true));
    }

    @Test
    public void canToggleJoinOptIn_blocksToggleWhenAlreadyMemberJoiningOrUnlocked() {
        assertTrue(WelcomeGate.canToggleJoinOptIn(false, false, false));
        assertFalse(WelcomeGate.canToggleJoinOptIn(true, false, false));
        assertFalse(WelcomeGate.canToggleJoinOptIn(false, true, false));
        assertFalse(WelcomeGate.canToggleJoinOptIn(false, false, true));
    }

    @Test
    public void shouldToastJoined_onlyOnJoinedOutcome() {
        assertTrue(WelcomeGate.shouldToastJoined(TelegramChannelClient.JoinOutcome.JOINED));
        assertFalse(WelcomeGate.shouldToastJoined(TelegramChannelClient.JoinOutcome.FAILED_PERMANENT));
        assertFalse(WelcomeGate.shouldToastJoined(TelegramChannelClient.JoinOutcome.FAILED_TRANSIENT));
        assertFalse(WelcomeGate.shouldToastJoined(null));
    }
}
