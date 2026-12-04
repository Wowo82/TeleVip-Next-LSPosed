package com.magiii.televipnext.virtuals.tgnet;

import com.magiii.televipnext.virtuals.tgnet.TelegramChannelClient.JoinOutcome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TelegramChannelClientTest {

    @Test
    public void normalizeUsernameHandlesAtLinksAndRejectsInvalidOrInviteLinks() {
        assertEquals("televipnext", TelegramChannelClient.normalizeUsername("televipnext"));
        assertEquals("televipnext", TelegramChannelClient.normalizeUsername("  @TeleVipNext  "));
        assertEquals("televipnext", TelegramChannelClient.normalizeUsername("https://t.me/TeleVipNext"));
        assertEquals("televipnext", TelegramChannelClient.normalizeUsername("http://t.me/televipnext/123"));
        assertEquals("televipnext", TelegramChannelClient.normalizeUsername("t.me/televipnext?start=1"));
        assertEquals("televipnext", TelegramChannelClient.normalizeUsername("telegram.me/televipnext"));
        assertEquals("televipnext", TelegramChannelClient.normalizeUsername("tg://resolve?domain=TeleVipNext&post=5"));
        assertEquals("news", TelegramChannelClient.normalizeUsername("@news"));

        assertNull(TelegramChannelClient.normalizeUsername(null));
        assertNull(TelegramChannelClient.normalizeUsername(""));
        assertNull(TelegramChannelClient.normalizeUsername("   "));
        assertNull(TelegramChannelClient.normalizeUsername("abc"));
        assertNull(TelegramChannelClient.normalizeUsername("https://t.me/+abcdef123456"));
        assertNull(TelegramChannelClient.normalizeUsername("https://t.me/joinchat/abcdef123456"));
        assertNull(TelegramChannelClient.normalizeUsername("1invalidstart"));
        assertNull(TelegramChannelClient.normalizeUsername("bad-name"));
    }

    @Test
    public void isChatMemberClassifiesCreatorMemberLeftAndKickedCorrectly() {
        assertTrue(TelegramChannelClient.isChatMember(false, false, false));
        assertTrue(TelegramChannelClient.isChatMember(true, false, false));
        assertTrue(TelegramChannelClient.isChatMember(true, true, false));
        assertFalse(TelegramChannelClient.isChatMember(false, true, false));
        assertFalse(TelegramChannelClient.isChatMember(false, false, true));
        assertFalse(TelegramChannelClient.isChatMember(false, true, true));
    }

    @Test
    public void isAlreadyParticipantErrorMatchesCaseInsensitively() {
        assertTrue(TelegramChannelClient.isAlreadyParticipantError("USER_ALREADY_PARTICIPANT"));
        assertTrue(TelegramChannelClient.isAlreadyParticipantError("400 user_already_participant"));
        assertFalse(TelegramChannelClient.isAlreadyParticipantError("CHANNELS_TOO_MUCH"));
        assertFalse(TelegramChannelClient.isAlreadyParticipantError(""));
        assertFalse(TelegramChannelClient.isAlreadyParticipantError(null));
    }

    @Test
    public void classifyJoinErrorDistinguishesJoinedPermanentAndTransientFailures() {
        assertEquals(JoinOutcome.JOINED, TelegramChannelClient.classifyJoinError("USER_ALREADY_PARTICIPANT"));
        assertEquals(JoinOutcome.JOINED, TelegramChannelClient.classifyJoinError("400 user_already_participant"));

        assertEquals(JoinOutcome.FAILED_PERMANENT, TelegramChannelClient.classifyJoinError("CHANNELS_TOO_MUCH"));
        assertEquals(JoinOutcome.FAILED_PERMANENT, TelegramChannelClient.classifyJoinError("CHANNEL_PRIVATE"));
        assertEquals(JoinOutcome.FAILED_PERMANENT, TelegramChannelClient.classifyJoinError("USER_BANNED_IN_CHANNEL"));
        assertEquals(JoinOutcome.FAILED_PERMANENT, TelegramChannelClient.classifyJoinError("USERNAME_NOT_OCCUPIED"));

        assertEquals(JoinOutcome.FAILED_TRANSIENT, TelegramChannelClient.classifyJoinError("FLOOD_WAIT_30"));
        assertEquals(JoinOutcome.FAILED_TRANSIENT, TelegramChannelClient.classifyJoinError("TIMEOUT"));
        assertEquals(JoinOutcome.FAILED_TRANSIENT, TelegramChannelClient.classifyJoinError("NETWORK_ERROR"));
        assertEquals(JoinOutcome.FAILED_TRANSIENT, TelegramChannelClient.classifyJoinError("503 Service Unavailable"));
        assertEquals(JoinOutcome.FAILED_TRANSIENT, TelegramChannelClient.classifyJoinError(""));
        assertEquals(JoinOutcome.FAILED_TRANSIENT, TelegramChannelClient.classifyJoinError(null));
    }
}
