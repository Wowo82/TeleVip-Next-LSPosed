package com.magiii.televipnext.features.ghostMode;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LocalReadWatermarkTest {

    @Before
    @After
    public void resetState() {
        LocalReadWatermark.clearCacheForTest();
    }

    @Test
    public void scopeMatchingSeparatesPrivateAndChannelAndIgnoresEncrypted() {
        long privateUser = 123456L;
        long groupOrChannel = -1001234567890L;
        long encrypted = (1L << 62) | 42L;

        assertTrue(LocalReadWatermark.isScopeHidden(privateUser, true, false));
        assertFalse(LocalReadWatermark.isScopeHidden(groupOrChannel, true, false));

        assertFalse(LocalReadWatermark.isScopeHidden(privateUser, false, true));
        assertTrue(LocalReadWatermark.isScopeHidden(groupOrChannel, false, true));

        assertTrue(LocalReadWatermark.isScopeHidden(privateUser, true, true));
        assertTrue(LocalReadWatermark.isScopeHidden(groupOrChannel, true, true));

        assertFalse(LocalReadWatermark.isScopeHidden(privateUser, false, false));
        assertFalse(LocalReadWatermark.isScopeHidden(groupOrChannel, false, false));
        assertFalse(LocalReadWatermark.isScopeHidden(encrypted, true, true));
        assertFalse(LocalReadWatermark.isScopeHidden(0L, true, true));
    }

    @Test
    public void reconcilePreservesReadPositionAndClearsUnreadWhenNoNewMessages() {
        LocalReadWatermark.WatermarkEntry wm = new LocalReadWatermark.WatermarkEntry();
        wm.readMaxId = 1000;

        // Server still thinks user stopped at 950 with 50 unread, top_message is 1000
        LocalReadWatermark.DialogReconcileResult res = LocalReadWatermark.reconcileDialogState(
                wm, 950, 1000, 50, 0, 0, 0, true, Boolean.FALSE, -1);

        assertTrue(res.modified);
        assertFalse(res.pruned);
        assertFalse(res.needsAsyncUnreadRefinement);
        assertEquals(1000, res.newReadInboxMaxId);
        assertEquals(0, res.newUnreadCount);
        assertEquals(1000, wm.readMaxId);
    }

    @Test
    public void reconcileClampsNewUnreadAndRequestsAsyncRefinementWhenNewMessagesArrive() {
        LocalReadWatermark.WatermarkEntry wm = new LocalReadWatermark.WatermarkEntry();
        wm.readMaxId = 1000;

        // 3 new incoming messages arrived (1001, 1002, 1003); server reports read=950, unread=53
        LocalReadWatermark.DialogReconcileResult res = LocalReadWatermark.reconcileDialogState(
                wm, 950, 1003, 53, 0, 0, 0, true, Boolean.FALSE, -1);

        assertTrue(res.modified);
        assertFalse(res.pruned);
        assertTrue(res.needsAsyncUnreadRefinement);
        assertEquals(1000, res.newReadInboxMaxId);
        assertEquals(3, res.newUnreadCount);
    }

    @Test
    public void reconcileUsesExactResponseCountOrCachedSqlCountWithoutAsyncRefinement() {
        LocalReadWatermark.WatermarkEntry wm = new LocalReadWatermark.WatermarkEntry();
        wm.readMaxId = 1000;

        // Exact count directly from channelDifferenceTooLong messages slice
        LocalReadWatermark.DialogReconcileResult fromResp = LocalReadWatermark.reconcileDialogState(
                wm, 950, 1005, 55, 0, 0, 0, true, Boolean.FALSE, 2);
        assertTrue(fromResp.modified);
        assertFalse(fromResp.needsAsyncUnreadRefinement);
        assertEquals(1000, fromResp.newReadInboxMaxId);
        assertEquals(2, fromResp.newUnreadCount);

        // Exact count from cached SQLite locallyReadCount (50 read in (950, 1000])
        wm.cachedServerReadId = 950;
        wm.cachedReadMaxId = 1000;
        wm.cachedLocallyReadCount = 50;
        LocalReadWatermark.DialogReconcileResult fromCache = LocalReadWatermark.reconcileDialogState(
                wm, 950, 1005, 53, 0, 0, 0, true, Boolean.FALSE, -1);
        assertTrue(fromCache.modified);
        assertFalse(fromCache.needsAsyncUnreadRefinement);
        assertEquals(1000, fromCache.newReadInboxMaxId);
        assertEquals(3, fromCache.newUnreadCount);
    }

    @Test
    public void reconcileAllowsZeroUnreadWhenOnlyNewTopMessageIsOutgoing() {
        LocalReadWatermark.WatermarkEntry wm = new LocalReadWatermark.WatermarkEntry();
        wm.readMaxId = 1000;
        wm.cachedServerReadId = 950;
        wm.cachedReadMaxId = 1000;
        wm.cachedLocallyReadCount = 50;

        // Top message 1001 is outgoing (sent from another device), all 50 incoming were read locally
        LocalReadWatermark.DialogReconcileResult res = LocalReadWatermark.reconcileDialogState(
                wm, 950, 1001, 50, 0, 0, 0, true, Boolean.TRUE, -1);
        assertTrue(res.modified);
        assertEquals(1000, res.newReadInboxMaxId);
        assertEquals(0, res.newUnreadCount);
    }

    @Test
    public void reconcilePrunesOnlyOnRawServerSyncNotOnStoragePut() {
        LocalReadWatermark.WatermarkEntry wm = new LocalReadWatermark.WatermarkEntry();
        wm.readMaxId = 1000;

        // Storage put seeing already-patched read_inbox_max_id == 1000 MUST NOT prune watermark
        LocalReadWatermark.DialogReconcileResult storagePut = LocalReadWatermark.reconcileDialogState(
                wm, 1000, 1000, 0, 0, 0, 0, false, null, -1);
        assertFalse(storagePut.modified);
        assertFalse(storagePut.pruned);
        assertEquals(1000, wm.readMaxId);

        // Raw server RPC returning read_inbox_max_id >= 1000 DOES prune watermark
        LocalReadWatermark.DialogReconcileResult rawServer = LocalReadWatermark.reconcileDialogState(
                wm, 1000, 1005, 5, 0, 0, 0, true, null, -1);
        assertFalse(rawServer.modified);
        assertTrue(rawServer.pruned);
        assertEquals(0, wm.readMaxId);
        assertEquals(1000, rawServer.newReadInboxMaxId);
        assertEquals(5, rawServer.newUnreadCount);
    }

    @Test
    public void reconcileClearsMentionsReactionsAndPollVotesUpToClearedWatermark() {
        LocalReadWatermark.WatermarkEntry wm = new LocalReadWatermark.WatermarkEntry();
        wm.readMaxId = 1000;
        wm.clearedMentionsAtId = 1000;
        wm.clearedReactionsAtId = 1000;
        wm.clearedPollVotesAtId = 1000;

        LocalReadWatermark.DialogReconcileResult res = LocalReadWatermark.reconcileDialogState(
                wm, 950, 1000, 50, 2, 3, 1, true, Boolean.FALSE, -1);
        assertTrue(res.modified);
        assertEquals(0, res.newUnreadMentions);
        assertEquals(0, res.newUnreadReactions);
        assertEquals(0, res.newUnreadPollVotes);

        // Once a newer message 1005 arrives, server mentions/reactions above watermark are NOT hidden
        LocalReadWatermark.DialogReconcileResult newer = LocalReadWatermark.reconcileDialogState(
                wm, 950, 1005, 55, 1, 2, 1, true, Boolean.FALSE, 5);
        assertEquals(1, newer.newUnreadMentions);
        assertEquals(2, newer.newUnreadReactions);
        assertEquals(1, newer.newUnreadPollVotes);
    }

    @Test
    public void reconcileReadUpdateProtectsAgainstStalePartialOtherDeviceReadAndIgnoresEqualSynthetic() {
        LocalReadWatermark.WatermarkEntry wm = new LocalReadWatermark.WatermarkEntry();
        wm.readMaxId = 1000;
        wm.lastKnownTopId = 1000;

        // Another device partially read up to 970 with still_unread_count=30
        LocalReadWatermark.ReadUpdateReconcileResult stale = LocalReadWatermark.reconcileReadUpdate(
                wm, 970, 30, 0);
        assertTrue(stale.modified);
        assertFalse(stale.pruned);
        assertEquals(1000, stale.newMaxId);
        assertEquals(0, stale.newStillUnreadCount);
        assertEquals(1000, wm.readMaxId);

        // Synthetic update from our own patched dialog (max_id == 1000) MUST NOT prune
        LocalReadWatermark.ReadUpdateReconcileResult equalSynthetic = LocalReadWatermark.reconcileReadUpdate(
                wm, 1000, 0, 0);
        assertFalse(equalSynthetic.modified);
        assertFalse(equalSynthetic.pruned);
        assertEquals(1000, wm.readMaxId);

        // Another device read past our local watermark (1010 > 1000) -> prune
        LocalReadWatermark.ReadUpdateReconcileResult caughtUp = LocalReadWatermark.reconcileReadUpdate(
                wm, 1010, 0, 0);
        assertFalse(caughtUp.modified);
        assertTrue(caughtUp.pruned);
        assertEquals(0, wm.readMaxId);
    }

    @Test
    public void serializationRoundTripAndBoundedEvictionAndRecordHelpers() {
        Map<Long, LocalReadWatermark.WatermarkEntry> map = new HashMap<>();
        for (int i = 1; i <= LocalReadWatermark.MAX_ENTRIES_PER_ACCOUNT + 20; i++) {
            LocalReadWatermark.WatermarkEntry e = new LocalReadWatermark.WatermarkEntry();
            e.readMaxId = 100 + i;
            e.clearedMentionsAtId = i % 2 == 0 ? 100 + i : 0;
            e.clearedReactionsAtId = i % 3 == 0 ? 100 + i : 0;
            e.clearedPollVotesAtId = i % 5 == 0 ? 100 + i : 0;
            e.lastKnownTopId = 105 + i;
            e.updatedAtMs = i * 1000L;
            map.put((long) i, e);
        }

        String serialized = LocalReadWatermark.serializeEntries(map);
        Map<Long, LocalReadWatermark.WatermarkEntry> parsed = LocalReadWatermark.parseEntries(serialized);
        assertEquals(LocalReadWatermark.MAX_ENTRIES_PER_ACCOUNT, parsed.size());
        // Oldest 20 evicted, newest preserved
        assertNull(parsed.get(1L));
        assertNull(parsed.get(20L));
        LocalReadWatermark.WatermarkEntry newest = parsed.get((long) (LocalReadWatermark.MAX_ENTRIES_PER_ACCOUNT + 20));
        assertNotNull(newest);
        assertEquals(100 + LocalReadWatermark.MAX_ENTRIES_PER_ACCOUNT + 20, newest.readMaxId);

        // Record / server catch-up / remove lifecycle
        LocalReadWatermark.recordLocalRead(0, -100999L, 500);
        LocalReadWatermark.recordLocalRead(0, -100999L, 450); // lower must not regress
        assertEquals(500, LocalReadWatermark.getWatermarkSnapshot(0, -100999L).readMaxId);

        LocalReadWatermark.recordLocalRead(0, -100999L, Integer.MAX_VALUE); // sentinel ignored
        assertEquals(500, LocalReadWatermark.getWatermarkSnapshot(0, -100999L).readMaxId);

        LocalReadWatermark.onServerCaughtUp(0, -100999L, 500);
        assertNull(LocalReadWatermark.getWatermarkSnapshot(0, -100999L));

        LocalReadWatermark.recordLocalRead(0, 777L, 88);
        LocalReadWatermark.removeWatermark(0, 777L);
        assertNull(LocalReadWatermark.getWatermarkSnapshot(0, 777L));
    }
}
