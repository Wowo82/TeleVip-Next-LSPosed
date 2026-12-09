package com.magiii.televipnext.features.ghostMode;

import com.magiii.televipnext.Configs.ConfigItem;
import com.magiii.televipnext.Configs.ConfigManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HideSeenTest {

    private ConfigItem savedHideSeen;
    private ConfigItem savedHideSeenPrivate;
    private ConfigItem savedHideSeenChannel;

    @SuppressWarnings("unused")
    private static class FakeInputPeer {
        long user_id;
        long chat_id;
        long channel_id;

        static FakeInputPeer user(long id) {
            FakeInputPeer p = new FakeInputPeer();
            p.user_id = id;
            return p;
        }

        static FakeInputPeer chat(long id) {
            FakeInputPeer p = new FakeInputPeer();
            p.chat_id = id;
            return p;
        }

        static FakeInputPeer channel(long id) {
            FakeInputPeer p = new FakeInputPeer();
            p.channel_id = id;
            return p;
        }

        static FakeInputPeer self() {
            return new FakeInputPeer();
        }
    }

    @SuppressWarnings("unused")
    private static class TL_messages_readMentions {
        FakeInputPeer peer;
        TL_messages_readMentions(FakeInputPeer peer) { this.peer = peer; }
    }

    @SuppressWarnings("unused")
    private static class TL_messages_readReactions {
        FakeInputPeer peer;
        TL_messages_readReactions(FakeInputPeer peer) { this.peer = peer; }
    }

    @SuppressWarnings("unused")
    private static class TL_messages_readPollVotes {
        FakeInputPeer peer;
        TL_messages_readPollVotes(FakeInputPeer peer) { this.peer = peer; }
    }

    @SuppressWarnings("unused")
    private static class TL_messages_readSavedHistory {
        FakeInputPeer parent_peer;
        FakeInputPeer peer;
        TL_messages_readSavedHistory(FakeInputPeer parentPeer, FakeInputPeer peer) {
            this.parent_peer = parentPeer;
            this.peer = peer;
        }
    }

    @SuppressWarnings("unused")
    private static class TL_messages_readHistory {
        FakeInputPeer peer;
        TL_messages_readHistory(FakeInputPeer peer) { this.peer = peer; }
    }

    @SuppressWarnings("unused")
    private static class TL_other_unrelatedRequest {
    }

    @Before
    public void setUp() {
        savedHideSeen = ConfigManager.hideSeen;
        savedHideSeenPrivate = ConfigManager.hideSeenPrivateChat;
        savedHideSeenChannel = ConfigManager.hideSeenChannel;
    }

    @After
    public void tearDown() {
        ConfigManager.hideSeen = savedHideSeen;
        ConfigManager.hideSeenPrivateChat = savedHideSeenPrivate;
        ConfigManager.hideSeenChannel = savedHideSeenChannel;
    }

    private void setHideSeenFlags(boolean privateEnabled, boolean channelEnabled) {
        ConfigManager.hideSeenPrivateChat = new ConfigItem(ConfigItem.SWITCH, "private", privateEnabled, null);
        ConfigManager.hideSeenChannel = new ConfigItem(ConfigItem.SWITCH, "channel", channelEnabled, null);
        ConfigManager.hideSeen = new ConfigItem(ConfigItem.SWITCH, "hideSeen", privateEnabled || channelEnabled, null);
    }

    @Test
    public void blocksAllNewReadRpcsWhenBothPrivateAndChannelEnabled() {
        setHideSeenFlags(true, true);

        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.user(42L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.channel(100L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readReactions(FakeInputPeer.user(42L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readReactions(FakeInputPeer.chat(200L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readPollVotes(FakeInputPeer.channel(100L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readSavedHistory(FakeInputPeer.channel(100L), FakeInputPeer.user(42L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_other_unrelatedRequest()));
        assertFalse(HideSeen.isReadMessageRequest(null));
    }

    @Test
    public void privateOnlyBlocksPrivateNewReadRpcsAndAllowsChannelGroupOnes() {
        setHideSeenFlags(true, false);

        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.user(42L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.channel(100L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.chat(200L))));

        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readReactions(FakeInputPeer.user(42L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readReactions(FakeInputPeer.channel(100L))));

        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readPollVotes(FakeInputPeer.user(42L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readPollVotes(FakeInputPeer.chat(200L))));

        // Saved Messages subdialog with a user peer is private; MonoForum channel DM is channel-scoped
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readSavedHistory(FakeInputPeer.self(), FakeInputPeer.user(42L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readSavedHistory(FakeInputPeer.channel(100L), FakeInputPeer.user(42L))));
    }

    @Test
    public void channelOnlyBlocksChannelGroupNewReadRpcsAndAllowsPrivateOnes() {
        setHideSeenFlags(false, true);

        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.user(42L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.channel(100L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.chat(200L))));

        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readReactions(FakeInputPeer.user(42L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readReactions(FakeInputPeer.channel(100L))));

        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readPollVotes(FakeInputPeer.user(42L))));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readPollVotes(FakeInputPeer.chat(200L))));

        // MonoForum direct message has parent_peer = InputPeerChannel
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readSavedHistory(FakeInputPeer.channel(100L), FakeInputPeer.user(42L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readSavedHistory(FakeInputPeer.self(), FakeInputPeer.user(42L))));
    }

    @Test
    public void handlesNullPeersAndDisabledFlagsSafely() {
        setHideSeenFlags(false, false);
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readMentions(FakeInputPeer.user(42L))));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readHistory(FakeInputPeer.user(42L))));

        setHideSeenFlags(true, false);
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readMentions(null)));
        assertTrue(HideSeen.isReadMessageRequest(new TL_messages_readSavedHistory(null, null)));

        setHideSeenFlags(false, true);
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readMentions(null)));
        assertFalse(HideSeen.isReadMessageRequest(new TL_messages_readSavedHistory(null, null)));
    }

    @Test
    public void identifiesAffectedHistoryReadRequests() {
        assertTrue(HideSeen.isAffectedHistoryReadRequest(new TL_messages_readMentions(FakeInputPeer.user(1L))));
        assertTrue(HideSeen.isAffectedHistoryReadRequest(new TL_messages_readReactions(FakeInputPeer.user(1L))));
        assertTrue(HideSeen.isAffectedHistoryReadRequest(new TL_messages_readPollVotes(FakeInputPeer.user(1L))));
        assertFalse(HideSeen.isAffectedHistoryReadRequest(new TL_messages_readSavedHistory(FakeInputPeer.self(), FakeInputPeer.user(1L))));
        assertFalse(HideSeen.isAffectedHistoryReadRequest(new TL_messages_readHistory(FakeInputPeer.user(1L))));
    }
}
