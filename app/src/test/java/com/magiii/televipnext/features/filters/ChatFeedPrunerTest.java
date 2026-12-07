package com.magiii.televipnext.features.filters;

import com.magiii.televipnext.features.filters.ChatFeedPruner.FeedViewState;
import com.magiii.televipnext.features.filters.ChatFeedPruner.ItemInspector;
import com.magiii.televipnext.features.filters.ChatFeedPruner.ItemKind;
import com.magiii.televipnext.features.filters.ChatFeedPruner.PruneResult;
import com.magiii.televipnext.features.filters.MessageFilterConfig.FilterRule;
import com.magiii.televipnext.features.filters.MessageFilterConfig.ShadowBanEntry;
import com.magiii.televipnext.features.filters.MessageFilterConfig.State;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MatchKind;
import com.magiii.televipnext.features.filters.MessageFilterEngine.MessageSnapshot;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChatFeedPrunerTest {

    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    private static final int DAY1_SEC = 1_765_065_600 + 3600; // 2025-12-07 01:00 UTC
    private static final int DAY2_SEC = DAY1_SEC + 86_400;    // 2025-12-08 01:00 UTC

    private static final class FakeFeedItem {
        final ItemKind kind;
        final int id;
        final int dateSec;
        final String text;

        FakeFeedItem(ItemKind kind, int id, int dateSec, String text) {
            this.kind = kind;
            this.id = id;
            this.dateSec = dateSec;
            this.text = text;
        }

        static FakeFeedItem msg(int id, int dateSec, String text) {
            return new FakeFeedItem(ItemKind.REAL_MESSAGE, id, dateSec, text);
        }

        static FakeFeedItem dateHeader(int dateSec, String label) {
            return new FakeFeedItem(ItemKind.DATE_HEADER, 0, dateSec, label);
        }

        static FakeFeedItem unreadDivider() {
            return new FakeFeedItem(ItemKind.SPECIAL_SYSTEM, 0, 0, "UNREAD");
        }
    }

    private static final ItemInspector<FakeFeedItem> FAKE_INSPECTOR = new ItemInspector<FakeFeedItem>() {
        @Override
        public ItemKind getKind(FakeFeedItem item) {
            return item.kind;
        }

        @Override
        public int getMessageId(FakeFeedItem item) {
            return item.id;
        }

        @Override
        public int getDateSeconds(FakeFeedItem item) {
            return item.dateSec;
        }
    };

    @Test
    public void page2SameDayInsertAfterAllHiddenPage1PreservesTelegramListInvariants() {
        List<FakeFeedItem> live = new ArrayList<>();
        FeedViewState<FakeFeedItem> state = new FeedViewState<>();

        // Page 1: 50 hidden messages + Dec 8 header
        for (int id = 500; id > 450; id--) {
            live.add(FakeFeedItem.msg(id, DAY2_SEC, "spam #" + id));
        }
        live.add(FakeFeedItem.dateHeader(DAY2_SEC, "Dec 8"));

        PruneResult p1 = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, false, 10, UTC);
        assertTrue(p1.needsAdapterSync);
        assertEquals(50, p1.removedCount);
        assertTrue("All Page 1 items hidden -> RecyclerView sees 0 items", live.isEmpty());
        assertTrue(state.isPrunedActive());

        // Page 2 BEFORE didReceivedNotification: restore pristine full snapshot in-place
        boolean swapped = ChatFeedPruner.prepareForTelegramMutation(live, state);
        assertTrue(swapped);
        assertEquals("Telegram sees full unpruned Page 1 + DateHeader", 51, live.size());

        // Simulate Telegram inserting before trailing same-day DateHeader: live.add(live.size() - 1, msg)
        live.add(live.size() - 1, FakeFeedItem.msg(450, DAY2_SEC, "visible on dec 8"));
        live.add(live.size() - 1, FakeFeedItem.msg(449, DAY2_SEC, "spam #449"));

        // Page 2 AFTER didReceivedNotification: re-apply pruned view
        PruneResult p2 = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, true, 10, UTC);
        assertTrue(p2.needsAdapterSync);
        assertEquals(1, p2.remainingRealCount);
        assertEquals(2, live.size());
        assertEquals(450, live.get(0).id);
        assertEquals("Dec 8", live.get(1).text);
    }

    @Test
    public void pruneRemoves200ConsecutiveHiddenMessagesCompletely() {
        List<FakeFeedItem> live = new ArrayList<>();
        live.add(FakeFeedItem.msg(300, DAY2_SEC, "hello visible top"));
        for (int id = 299; id >= 100; id--) {
            live.add(FakeFeedItem.msg(id, DAY2_SEC, "spam #" + id));
        }
        live.add(FakeFeedItem.dateHeader(DAY2_SEC, "Dec 8"));
        live.add(FakeFeedItem.msg(99, DAY1_SEC, "hello visible bottom"));
        live.add(FakeFeedItem.dateHeader(DAY1_SEC, "Dec 7"));

        FeedViewState<FakeFeedItem> state = new FeedViewState<>();
        PruneResult res = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, false, 10, UTC);

        assertTrue(res.needsAdapterSync);
        assertEquals(200, res.removedCount);
        assertEquals(2, res.remainingRealCount);
        assertFalse(res.shouldCapEndReached);
        assertEquals(200, state.getHiddenItemCount());
        assertEquals(4, live.size());
        assertEquals(300, live.get(0).id);
        assertEquals(ItemKind.DATE_HEADER, live.get(1).kind);
        assertEquals(99, live.get(2).id);
        assertEquals(ItemKind.DATE_HEADER, live.get(3).kind);
    }

    @Test
    public void orphanDateHeadersArePrunedAndReappearAutomaticallyWhenVisibleMessageArrives() {
        List<FakeFeedItem> live = new ArrayList<>();
        live.add(FakeFeedItem.msg(202, DAY2_SEC, "spam 2"));
        live.add(FakeFeedItem.msg(201, DAY2_SEC, "spam 1"));
        live.add(FakeFeedItem.dateHeader(DAY2_SEC, "Dec 8"));
        live.add(FakeFeedItem.msg(100, DAY1_SEC, "normal dec 7"));
        live.add(FakeFeedItem.dateHeader(DAY1_SEC, "Dec 7"));

        FeedViewState<FakeFeedItem> state = new FeedViewState<>();
        PruneResult r1 = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, false, 10, UTC);
        assertTrue(r1.needsAdapterSync);
        assertEquals("Orphan Dec 8 header must be hidden", 2, live.size());
        assertEquals(100, live.get(0).id);
        assertEquals("Dec 7", live.get(1).text);

        // New visible message arrives on Dec 8 during didReceivedNotification
        assertTrue(ChatFeedPruner.prepareForTelegramMutation(live, state));
        live.add(0, FakeFeedItem.msg(203, DAY2_SEC + 60, "normal dec 8"));
        PruneResult r2 = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, true, 10, UTC);

        assertTrue(r2.needsAdapterSync);
        assertEquals(4, live.size());
        assertEquals(203, live.get(0).id);
        assertEquals("Dec 8", live.get(1).text);
        assertEquals(100, live.get(2).id);
        assertEquals("Dec 7", live.get(3).text);
    }

    @Test
    public void unreadDividerAndPendingIdsRestoreLosslesslyWhenLeavingHideMode() {
        List<FakeFeedItem> live = new ArrayList<>();
        live.add(FakeFeedItem.msg(-210002, DAY2_SEC + 10, "spam pending"));
        live.add(FakeFeedItem.msg(500, DAY2_SEC, "spam unread"));
        live.add(FakeFeedItem.unreadDivider());
        live.add(FakeFeedItem.msg(499, DAY2_SEC, "visible read"));
        live.add(FakeFeedItem.dateHeader(DAY2_SEC, "Dec 8"));
        live.add(FakeFeedItem.msg(498, DAY1_SEC, "spam dec 7"));
        live.add(FakeFeedItem.dateHeader(DAY1_SEC, "Dec 7"));

        FeedViewState<FakeFeedItem> state = new FeedViewState<>();
        ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, false, 10, UTC);
        assertEquals(3, live.size()); // [UNREAD, 499, Dec 8]
        assertEquals(ItemKind.SPECIAL_SYSTEM, live.get(0).kind);
        assertEquals(499, live.get(1).id);
        assertEquals("Dec 8", live.get(2).text);

        // Switching Hide -> Compact / Blur / Off restores exact original list losslessly
        PruneResult restored = ChatFeedPruner.restoreFullView(live, state, FAKE_INSPECTOR, false);
        assertTrue(restored.needsAdapterSync);
        assertFalse(state.isPrunedActive());
        assertEquals(7, live.size());
        assertEquals(-210002, live.get(0).id);
        assertEquals(500, live.get(1).id);
        assertEquals(ItemKind.SPECIAL_SYSTEM, live.get(2).kind);
        assertEquals(499, live.get(3).id);
        assertEquals("Dec 8", live.get(4).text);
        assertEquals(498, live.get(5).id);
        assertEquals("Dec 7", live.get(6).text);
    }

    @Test
    public void ruleEditAndUnchangedNotificationFastPathWorkCleanly() {
        List<FakeFeedItem> live = new ArrayList<>();
        live.add(FakeFeedItem.msg(10, DAY2_SEC, "spam alpha"));
        live.add(FakeFeedItem.msg(9, DAY2_SEC, "spam promo"));
        live.add(FakeFeedItem.msg(8, DAY2_SEC, "mega promo"));
        live.add(FakeFeedItem.msg(7, DAY2_SEC, "clean msg"));
        live.add(FakeFeedItem.dateHeader(DAY2_SEC, "Dec 8"));

        FeedViewState<FakeFeedItem> state = new FeedViewState<>();
        ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.contains("spam"), false, false, 10, UTC);
        assertEquals(3, live.size()); // [8, 7, Dec 8]

        // Notification that does NOT mutate liveList hits zero-cost fast path
        assertTrue(ChatFeedPruner.prepareForTelegramMutation(live, state));
        assertEquals(5, live.size());
        assertTrue(ChatFeedPruner.restorePrunedViewIfRawUnchanged(live, state));
        assertEquals(3, live.size()); // [8, 7, Dec 8]

        // Live rule edit: change "spam" -> "promo"
        PruneResult edited = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.contains("promo"), true, false, 10, UTC);
        assertTrue(edited.needsAdapterSync);
        assertEquals(3, live.size()); // [10, 7, Dec 8]
        assertEquals(10, live.get(0).id);
        assertEquals(7, live.get(1).id);
        assertEquals("Dec 8", live.get(2).text);
    }

    @Test
    public void externalClearChatDataDiscardsStaleSnapshotInsteadOfResurrectingMessages() {
        List<FakeFeedItem> live = new ArrayList<>();
        live.add(FakeFeedItem.msg(10, DAY2_SEC, "spam"));
        live.add(FakeFeedItem.msg(9, DAY2_SEC, "visible"));
        live.add(FakeFeedItem.dateHeader(DAY2_SEC, "Dec 8"));

        FeedViewState<FakeFeedItem> state = new FeedViewState<>();
        ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, false, 10, UTC);
        assertEquals(2, live.size());

        // External clearChatData() clears ChatActivity.messages
        live.clear();
        assertFalse("Cleared chat must discard stale snapshot",
                ChatFeedPruner.prepareForTelegramMutation(live, state));
        assertFalse(state.isPrunedActive());
        assertTrue(live.isEmpty());
    }

    @Test
    public void emptyPageCapTriggersOnConsecutiveAllHiddenHistoryLoadsAndIgnoresRealtimeSpam() {
        List<FakeFeedItem> live = new ArrayList<>();
        FeedViewState<FakeFeedItem> state = new FeedViewState<>();

        // Simulate 3 all-hidden history pages (cap = 4)
        for (int page = 0; page < 3; page++) {
            boolean swapped = ChatFeedPruner.prepareForTelegramMutation(live, state);
            int high = 500 - page * 50;
            for (int id = high; id > high - 50; id--) {
                live.add(FakeFeedItem.msg(id, DAY2_SEC, "spam"));
            }
            PruneResult r = ChatFeedPruner.applyHideView(
                    live, state, FAKE_INSPECTOR, item -> true, false, swapped, 4, UTC);
            assertFalse("Page " + (page + 1) + " below cap must not stop pagination", r.shouldCapEndReached);
            assertTrue(live.isEmpty());
        }

        // Real-time incoming spam messages at newest end (id > 500) must NOT trigger history cap
        for (int rt = 501; rt <= 520; rt++) {
            boolean swapped = ChatFeedPruner.prepareForTelegramMutation(live, state);
            live.add(0, FakeFeedItem.msg(rt, DAY2_SEC, "spam realtime"));
            PruneResult r = ChatFeedPruner.applyHideView(
                    live, state, FAKE_INSPECTOR, item -> true, false, swapped, 4, UTC);
            assertFalse("Real-time incoming spam must never trip history endReached cap", r.shouldCapEndReached);
        }

        // 4th all-hidden older history page hits cap
        boolean swapped = ChatFeedPruner.prepareForTelegramMutation(live, state);
        for (int id = 350; id > 300; id--) {
            live.add(FakeFeedItem.msg(id, DAY2_SEC, "spam"));
        }
        PruneResult capped = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> true, false, swapped, 4, UTC);
        assertTrue("4th consecutive all-hidden history page must cap endReached", capped.shouldCapEndReached);

        // If a page reveals even 1 visible message, empty-page counter resets to 0
        swapped = ChatFeedPruner.prepareForTelegramMutation(live, state);
        live.add(FakeFeedItem.msg(299, DAY1_SEC, "visible"));
        PruneResult reset = ChatFeedPruner.applyHideView(
                live, state, FAKE_INSPECTOR, item -> item.text.startsWith("spam"), false, swapped, 4, UTC);
        assertFalse(reset.shouldCapEndReached);
        assertEquals(0, state.consecutiveEmptyPrunes);
    }

    @Test
    public void localTimezoneDayKeySplitsAtLocalMidnightNotUtc() {
        TimeZone vnTz = TimeZone.getTimeZone("GMT+07:00");
        int beforeLocalMidnight = 1_765_126_799;
        int afterLocalMidnight = 1_765_126_801;

        assertEquals("Same UTC day",
                ChatFeedPruner.computeLocalDayKey(beforeLocalMidnight, UTC),
                ChatFeedPruner.computeLocalDayKey(afterLocalMidnight, UTC));
        assertEquals("Adjacent GMT+7 local days",
                ChatFeedPruner.computeLocalDayKey(beforeLocalMidnight, vnTz) + 1,
                ChatFeedPruner.computeLocalDayKey(afterLocalMidnight, vnTz));
    }

    @Test
    public void shadowBannedChannelAndDmDisplayNormallyInChatViewButStayFilteredOutside() {
        State st = new State();
        st.enabled = true;
        st.hideBlockedUsers = false;
        st.displayMode = MessageFilterConfig.MODE_HIDE;
        st.shadowBans.add(new ShadowBanEntry(1234567890L, "daily_news", "Daily News"));
        st.shadowBans.add(new ShadowBanEntry(555666L, "annoying_user", "Annoying User"));
        st.shadowBans.add(new ShadowBanEntry(999888L, "other_ban", "Other Ban"));
        FilterRule kw = new FilterRule("#ad");
        kw.label = "Ads";
        st.rules.add(kw);
        st.normalize();

        // 1. Opening shadow-banned broadcast channel directly -> displays normally in chat view
        MessageSnapshot channelPost = new MessageSnapshot();
        channelPost.dialogId = -1234567890L;
        channelPost.senderId = -1234567890L;
        channelPost.messageId = 10;
        channelPost.broadcastChannel = true;
        channelPost.text = "Normal daily update";

        assertTrue(MessageFilterEngine.isDirectSelfShadowBanChat(st, channelPost));
        assertFalse("Intentionally opened shadow-banned channel must show normally in ChatView",
                MessageFilterEngine.evaluateForChatView(st, channelPost).isMatched());
        assertEquals("Outside ChatView (notifications/download/chatlist), channel stays shadow-banned",
                MatchKind.SHADOW_BAN,
                MessageFilterEngine.evaluate(st, channelPost).kind);

        // 2. Keyword rule inside shadow-banned channel still applies independently
        MessageSnapshot channelAd = new MessageSnapshot();
        channelAd.dialogId = -1234567890L;
        channelAd.senderId = -1234567890L;
        channelAd.messageId = 11;
        channelAd.broadcastChannel = true;
        channelAd.text = "Buy now #ad";
        assertEquals("Keyword rules must still filter ads inside an opened shadow-banned channel",
                MatchKind.GLOBAL_RULE,
                MessageFilterEngine.evaluateForChatView(st, channelAd).kind);

        // 3. Forward from ANOTHER shadow-banned peer inside this channel still gets filtered
        MessageSnapshot fwdOtherBan = new MessageSnapshot();
        fwdOtherBan.dialogId = -1234567890L;
        fwdOtherBan.senderId = -1234567890L;
        fwdOtherBan.forwardPeerId = -999888L;
        fwdOtherBan.forwarded = true;
        fwdOtherBan.messageId = 12;
        fwdOtherBan.broadcastChannel = true;
        fwdOtherBan.text = "Cross-post";
        assertEquals("Forward from another shadow-banned peer must still be filtered",
                MatchKind.SHADOW_BAN,
                MessageFilterEngine.evaluateForChatView(st, fwdOtherBan).kind);

        // 4. Opening 1-on-1 DM with shadow-banned user -> displays normally in chat view, filtered outside
        MessageSnapshot dmMsg = new MessageSnapshot();
        dmMsg.dialogId = 555666L;
        dmMsg.senderId = 555666L;
        dmMsg.messageId = 20;
        dmMsg.privateChat = true;
        dmMsg.text = "Hey there";
        assertFalse("Intentionally opened shadow-banned DM must show normally in ChatView",
                MessageFilterEngine.evaluateForChatView(st, dmMsg).isMatched());
        assertEquals("Outside ChatView, shadow-banned DM stays filtered",
                MatchKind.SHADOW_BAN,
                MessageFilterEngine.evaluate(st, dmMsg).kind);

        // 5. Same shadow-banned user speaking in a shared Group -> STILL shadow-banned in ChatView!
        MessageSnapshot groupMsg = new MessageSnapshot();
        groupMsg.dialogId = -1007777777777L;
        groupMsg.senderId = 555666L;
        groupMsg.messageId = 30;
        groupMsg.broadcastChannel = false;
        groupMsg.privateChat = false;
        groupMsg.text = "Spamming group";
        assertEquals("Shadow-banned user in a shared group must remain filtered in ChatView",
                MatchKind.SHADOW_BAN,
                MessageFilterEngine.evaluateForChatView(st, groupMsg).kind);

        // 6. Forward from shadow-banned channel into a shared Group -> STILL shadow-banned in ChatView!
        MessageSnapshot fwdInGroup = new MessageSnapshot();
        fwdInGroup.dialogId = -1007777777777L;
        fwdInGroup.senderId = 4242L;
        fwdInGroup.forwardPeerId = -1234567890L;
        fwdInGroup.forwarded = true;
        fwdInGroup.messageId = 31;
        fwdInGroup.text = "Look at this channel post";
        assertEquals("Forwarded post from shadow-banned channel in another chat must remain filtered",
                MatchKind.SHADOW_BAN,
                MessageFilterEngine.evaluateForChatView(st, fwdInGroup).kind);
    }
}
