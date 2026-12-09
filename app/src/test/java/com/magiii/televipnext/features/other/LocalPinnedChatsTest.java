package com.magiii.televipnext.features.other;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LocalPinnedChatsTest {

    @Test
    public void parseAndSerializeDialogIdsHandlesEdgeCases() {
        assertTrue(LocalPinnedChats.parseDialogIdList(null).isEmpty());
        assertTrue(LocalPinnedChats.parseDialogIdList("").isEmpty());
        assertTrue(LocalPinnedChats.parseDialogIdList("   ").isEmpty());

        List<Long> parsed = LocalPinnedChats.parseDialogIdList(" 123, -100999, bad, 0, 123, -456 , ");
        assertEquals(Arrays.asList(123L, -100999L, -456L), parsed);
        assertEquals("123,-100999,-456", LocalPinnedChats.serializeDialogIdList(parsed));

        assertEquals("", LocalPinnedChats.serializeDialogIdList(null));
        assertEquals("", LocalPinnedChats.serializeDialogIdList(Collections.emptyList()));
        assertEquals("10,-20", LocalPinnedChats.serializeDialogIdList(Arrays.asList(10L, 0L, null, -20L, 10L)));
    }

    @Test
    public void isEncryptedDialogDetectsEncryptedBitWithoutNegativeSignBit() {
        assertFalse(LocalPinnedChats.isEncryptedDialog(0L));
        assertFalse(LocalPinnedChats.isEncryptedDialog(123456789L));
        assertFalse(LocalPinnedChats.isEncryptedDialog(-1001234567890L));
        assertTrue(LocalPinnedChats.isEncryptedDialog((1L << 62) | 42L));
        assertFalse(LocalPinnedChats.isEncryptedDialog((1L << 63) | (1L << 62) | 42L));
    }

    @Test
    public void isMainPinLimitKeyMatchesOnlyMainChatLimitKeys() {
        assertTrue(LocalPinnedChats.isMainPinLimitKey("maxPinnedDialogsCountDefault"));
        assertTrue(LocalPinnedChats.isMainPinLimitKey("maxPinnedDialogsCountPremium"));
        assertTrue(LocalPinnedChats.isMainPinLimitKey("pinned_dialogs_count_max_default"));
        assertTrue(LocalPinnedChats.isMainPinLimitKey("pinned_dialogs_count_max_premium"));
        assertTrue(LocalPinnedChats.isMainPinLimitKey("dialogFiltersPinnedLimitDefault"));
        assertTrue(LocalPinnedChats.isMainPinLimitKey("dialogFiltersPinnedLimitPremium"));
        assertTrue(LocalPinnedChats.isMainPinLimitKey("dialog_filters_pinned_limit_default"));
        assertTrue(LocalPinnedChats.isMainPinLimitKey("dialog_filters_pinned_limit_premium"));

        assertFalse(LocalPinnedChats.isMainPinLimitKey(null));
        assertFalse(LocalPinnedChats.isMainPinLimitKey("maxFolderPinnedDialogsCountDefault"));
        assertFalse(LocalPinnedChats.isMainPinLimitKey("saved_dialogs_pinned_limit_default"));
        assertFalse(LocalPinnedChats.isMainPinLimitKey("stories_pinned_to_top_count_max"));
    }

    @Test
    public void planPinRoutesUnderLimitToCloudAndOverflowToLocal() {
        List<Long> cloudFour = Arrays.asList(1L, 2L, 3L, 4L);
        LocalPinnedChats.PinActionPlan under = LocalPinnedChats.planPin(cloudFour, Arrays.asList(6L), 5L, 5);
        assertEquals(LocalPinnedChats.RpcAction.NORMAL_RPC, under.action);
        assertEquals(Arrays.asList(6L), under.localIds);

        List<Long> cloudFive = Arrays.asList(1L, 2L, 3L, 4L, 5L);
        LocalPinnedChats.PinActionPlan over1 = LocalPinnedChats.planPin(cloudFive, Collections.emptyList(), 6L, 5);
        assertEquals(LocalPinnedChats.RpcAction.SUPPRESS_RPC, over1.action);
        assertEquals(Arrays.asList(6L), over1.localIds);

        LocalPinnedChats.PinActionPlan over2 = LocalPinnedChats.planPin(cloudFive, over1.localIds, 7L, 5);
        assertEquals(LocalPinnedChats.RpcAction.SUPPRESS_RPC, over2.action);
        assertEquals(Arrays.asList(6L, 7L), over2.localIds);

        // Already in cloud: no duplicate local entry
        LocalPinnedChats.PinActionPlan existing = LocalPinnedChats.planPin(cloudFive, Arrays.asList(3L, 6L), 3L, 5);
        assertEquals(LocalPinnedChats.RpcAction.NORMAL_RPC, existing.action);
        assertEquals(Arrays.asList(6L), existing.localIds);
    }

    @Test
    public void planUnpinSuppressesLocalAndPromotesTopLocalWhenCloudUnpinned() {
        List<Long> cloudFive = Arrays.asList(1L, 2L, 3L, 4L, 5L);
        List<Long> localTwo = Arrays.asList(6L, 7L);

        // Unpin local #6 -> suppress RPC, cloud untouched
        LocalPinnedChats.UnpinActionPlan unpinLocal = LocalPinnedChats.planUnpin(cloudFive, localTwo, 6L, 5);
        assertEquals(LocalPinnedChats.RpcAction.SUPPRESS_RPC, unpinLocal.action);
        assertEquals(cloudFive, unpinLocal.cloudIds);
        assertEquals(Arrays.asList(7L), unpinLocal.localIds);

        // Unpin cloud #3 while local [6, 7] exists -> promote #6 to slot #5 and send reorder
        LocalPinnedChats.UnpinActionPlan unpinCloud = LocalPinnedChats.planUnpin(cloudFive, localTwo, 3L, 5);
        assertEquals(LocalPinnedChats.RpcAction.REORDER_CLOUD_RPC, unpinCloud.action);
        assertEquals(Arrays.asList(1L, 2L, 4L, 5L, 6L), unpinCloud.cloudIds);
        assertEquals(Arrays.asList(7L), unpinCloud.localIds);

        // Unpin cloud #3 when no local extra exists -> normal RPC
        LocalPinnedChats.UnpinActionPlan unpinNoLocal = LocalPinnedChats.planUnpin(cloudFive, Collections.emptyList(), 3L, 5);
        assertEquals(LocalPinnedChats.RpcAction.NORMAL_RPC, unpinNoLocal.action);
        assertEquals(Arrays.asList(1L, 2L, 4L, 5L), unpinNoLocal.cloudIds);
        assertTrue(unpinNoLocal.localIds.isEmpty());
    }

    @Test
    public void planReorderSplitsCloudAndLocalAndSuppressesRpcWhenCloudUnchanged() {
        List<Long> lastCloud = Arrays.asList(1L, 2L, 3L, 4L, 5L);

        // Reordering only #6 and #7 -> cloud order unchanged -> suppress server RPC
        LocalPinnedChats.ReorderPlan localOnly = LocalPinnedChats.planReorder(
                Arrays.asList(1L, 2L, 3L, 4L, 5L, 7L, 6L), lastCloud, 5);
        assertFalse(localOnly.shouldSendCloudRpc);
        assertEquals(lastCloud, localOnly.newCloud);
        assertEquals(Arrays.asList(7L, 6L), localOnly.newLocal);

        // Dragging #6 up to #2 -> top 5 changes to [1, 6, 2, 3, 4] and #5 demotes to local
        LocalPinnedChats.ReorderPlan promoted = LocalPinnedChats.planReorder(
                Arrays.asList(1L, 6L, 2L, 3L, 4L, 5L, 7L), lastCloud, 5);
        assertTrue(promoted.shouldSendCloudRpc);
        assertEquals(Arrays.asList(1L, 6L, 2L, 3L, 4L), promoted.newCloud);
        assertEquals(Arrays.asList(5L, 7L), promoted.newLocal);
    }

    @Test
    public void canonicalPinnedNumsKeepAllCloudStrictlyAboveLocalDescending() {
        List<Long> cloud = Arrays.asList(10L, 20L, 30L, 40L, 50L);
        List<Long> local = Arrays.asList(60L, 70L, 80L);

        Map<Long, Integer> nums = LocalPinnedChats.computeCanonicalPinnedNums(cloud, local);
        assertEquals(8, nums.size());
        assertTrue(nums.get(10L) > nums.get(20L));
        assertTrue(nums.get(20L) > nums.get(30L));
        assertTrue(nums.get(30L) > nums.get(40L));
        assertTrue(nums.get(40L) > nums.get(50L));
        assertTrue(nums.get(50L) > nums.get(60L));
        assertTrue(nums.get(60L) > nums.get(70L));
        assertTrue(nums.get(70L) > nums.get(80L));
        assertTrue(nums.get(80L) >= 1);
    }

    @Test
    public void reconcileMergeAndTrimBehaveSafely() {
        List<Long> reconciled = LocalPinnedChats.reconcileRemoteCloudPins(
                Arrays.asList(1L, 6L, 3L), Arrays.asList(6L, 7L, 8L));
        assertEquals(Arrays.asList(7L, 8L), reconciled);

        List<Long> merged = LocalPinnedChats.mergeUnpinExclusionList(
                Arrays.asList(1L, 2L, 3L), Arrays.asList(3L, 6L, 7L));
        assertEquals(Arrays.asList(1L, 2L, 3L, 6L, 7L), merged);

        List<Long> order = new ArrayList<>(Arrays.asList(1L, 2L, 3L, 4L, 5L, 6L, 7L));
        assertTrue(LocalPinnedChats.trimListToLimit(order, 5));
        assertEquals(Arrays.asList(1L, 2L, 3L, 4L, 5L), order);
        assertFalse(LocalPinnedChats.trimListToLimit(order, 5));
    }

    @Test
    public void detectPinnedNumCollisionDistinguishesFreshSyncFromActiveDrag() {
        assertTrue(LocalPinnedChats.detectPinnedNumCollision(Arrays.asList(5, 4, 3, 2, 1), 1));
        assertFalse(LocalPinnedChats.detectPinnedNumCollision(
                Arrays.asList(100005, 100004, 100003, 100002, 100001), 2));
        // Mid-drag: swapped cloud pin #5 temporarily drops to 2 while #1..#4 are still high cloud nums
        assertFalse(LocalPinnedChats.detectPinnedNumCollision(
                Arrays.asList(100005, 100004, 100003, 100002, 2), 2));
        assertFalse(LocalPinnedChats.detectPinnedNumCollision(Collections.emptyList(), 2));
        assertFalse(LocalPinnedChats.detectPinnedNumCollision(Arrays.asList(5, 4, 3), 0));
    }

    @Test
    public void classifyPinDialogCallerDistinguishesDirectUiAndServerUpdate() {
        assertEquals(
                LocalPinnedChats.PinCallerKind.USER_DIRECT,
                LocalPinnedChats.classifyPinDialogCaller(0L, false));
        assertEquals(
                LocalPinnedChats.PinCallerKind.USER_DIRECT,
                LocalPinnedChats.classifyPinDialogCaller(0L, true));
        assertEquals(
                LocalPinnedChats.PinCallerKind.USER_BATCHED_UI,
                LocalPinnedChats.classifyPinDialogCaller(-1L, false));
        assertEquals(
                LocalPinnedChats.PinCallerKind.SERVER_OR_REPLAY,
                LocalPinnedChats.classifyPinDialogCaller(-1L, true));
        assertEquals(
                LocalPinnedChats.PinCallerKind.SERVER_OR_REPLAY,
                LocalPinnedChats.classifyPinDialogCaller(42L, false));
    }

    @Test
    public void isPinnedOrderCleanDetectsInterleavedUnpinnedAndWrongOrder() {
        List<Long> expected = Arrays.asList(1L, 2L, 3L);

        assertTrue(LocalPinnedChats.isPinnedOrderClean(
                Arrays.asList(1L, 2L, 3L, 4L),
                Arrays.asList(true, true, true, false),
                expected));
        assertTrue(LocalPinnedChats.isPinnedOrderClean(
                Arrays.asList(1L, 2L, 3L),
                Arrays.asList(true, true, true),
                expected));
        // Unpinned chat interleaved before pinned chat (Bug A regression)
        assertFalse(LocalPinnedChats.isPinnedOrderClean(
                Arrays.asList(1L, 2L, 99L, 3L),
                Arrays.asList(true, true, false, true),
                expected));
        // Wrong order among pinned chats
        assertFalse(LocalPinnedChats.isPinnedOrderClean(
                Arrays.asList(1L, 3L, 2L, 4L),
                Arrays.asList(true, true, true, false),
                expected));
        // Extra pinned chat immediately after expected prefix
        assertFalse(LocalPinnedChats.isPinnedOrderClean(
                Arrays.asList(1L, 2L, 3L, 4L),
                Arrays.asList(true, true, true, true),
                expected));
    }

    @SuppressWarnings("unused")
    private static class FakeMessagesController {
        public void r() {}
        public void r(Object tlJsonObject) {}
        public void r(int unrelatedPrimitive) {}
        public static void r(String staticUnrelated) {}
        public int r(Object a, Object b) { return 0; }
    }

    @Test
    public void findApplyAppConfigMethodsMatchesZeroArgAndSingleObjectArgOnly() {
        List<java.lang.reflect.Method> found = LocalPinnedChats.findApplyAppConfigMethods(FakeMessagesController.class, "r");
        assertEquals(2, found.size());
        assertTrue(LocalPinnedChats.findApplyAppConfigMethods(FakeMessagesController.class, "missing").isEmpty());
        assertTrue(LocalPinnedChats.findApplyAppConfigMethods(null, "r").isEmpty());
    }
}
