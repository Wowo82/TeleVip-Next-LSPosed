package com.magiii.televipnext.features.filters;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/**
 * Pure-Java data-level message feed pruner for {@code MODE_HIDE} using an in-place
 * shadow-snapshot swap on {@code ChatActivity.messages}.
 *
 * <p>Architecture invariant:
 * <ul>
 *   <li>Telegram's {@code ChatActivity} couples {@code messages} tightly with internal maps
 *       ({@code messagesByDays}, {@code messagesByDaysSorted}, {@code messagesDict}) and
 *       assumes {@code messages.add(messages.size() - 1, obj)} is valid whenever a day already
 *       exists in {@code messagesByDays}.</li>
 *   <li>Before any message-mutating {@code ChatActivity#didReceivedNotification} runs,
 *       {@link #prepareForTelegramMutation} restores the exact unpruned {@code rawFullSnapshot}
 *       in-place into {@code ChatActivity.messages} so Telegram runs 100% natively without ever
 *       breaking internal invariants.</li>
 *   <li>Immediately after {@code didReceivedNotification} returns (before {@code RecyclerView}
 *       creates or binds any {@code ChatMessageCell} views), {@link #applyHideView} captures the
 *       updated {@code rawFullSnapshot}, builds the pruned {@code visibleSnapshot} (filtering
 *       matched messages and stripping orphan date headers), and swaps {@code visibleSnapshot}
 *       in-place into {@code ChatActivity.messages}.</li>
 *   <li>Leaving {@code MODE_HIDE} or editing rules live inside an open chat restores directly
 *       from {@code rawFullSnapshot} with 100% lossless ordering and zero merge heuristics.</li>
 * </ul>
 */
public final class ChatFeedPruner {

    public static final int DEFAULT_MAX_EMPTY_PRUNE_PAGES = 10;

    public enum ItemKind {
        REAL_MESSAGE,
        DATE_HEADER,
        SPECIAL_SYSTEM
    }

    public interface ItemInspector<T> {
        ItemKind getKind(T item);
        /** Telegram message ID (non-zero for {@link ItemKind#REAL_MESSAGE}; {@code 0} otherwise). */
        int getMessageId(T item);
        /** Unix timestamp in seconds ({@code > 0} for real messages &amp; date headers). */
        int getDateSeconds(T item);
    }

    public interface HidePredicate<T> {
        boolean shouldHide(T item);
    }

    public static final class PruneResult {
        public final boolean needsAdapterSync;
        public final int removedCount;
        public final int remainingRealCount;
        public final boolean shouldCapEndReached;

        public PruneResult(
                boolean needsAdapterSync,
                int removedCount,
                int remainingRealCount,
                boolean shouldCapEndReached) {
            this.needsAdapterSync = needsAdapterSync;
            this.removedCount = removedCount;
            this.remainingRealCount = remainingRealCount;
            this.shouldCapEndReached = shouldCapEndReached;
        }
    }

    /** Per-{@code ChatActivity} shadow-snapshot &amp; pagination-guard state. */
    public static final class FeedViewState<T> {
        ArrayList<T> rawFullSnapshot;
        ArrayList<T> visibleSnapshot;
        boolean prunedActive;

        // Nested didReceivedNotification tracking (UI thread only)
        public int didRecDepth = 0;
        public boolean swappedForNotification = false;

        // Consecutive all-hidden history pagination cap
        public int consecutiveEmptyPrunes = 0;
        public boolean cappedEndReached = false;
        int lastVisibleRealCount = 0;
        int oldestPositiveIdSeen = 0;

        // Fast-path config/mode tracking
        public int lastConfigVersion = -1;
        public int lastDisplayMode = -1;
        public int lastRevealEpoch = -1;

        public boolean isPrunedActive() {
            return prunedActive && rawFullSnapshot != null;
        }

        public int getHiddenItemCount() {
            if (!prunedActive || rawFullSnapshot == null || visibleSnapshot == null) return 0;
            return Math.max(0, rawFullSnapshot.size() - visibleSnapshot.size());
        }

        public void resetPaginationGuard() {
            consecutiveEmptyPrunes = 0;
            oldestPositiveIdSeen = 0;
        }

        void clearSnapshots() {
            rawFullSnapshot = null;
            visibleSnapshot = null;
            prunedActive = false;
        }
    }

    private ChatFeedPruner() {}

    /**
     * Computes Telegram's local-timezone calendar day index for a Unix timestamp in seconds.
     */
    public static int computeLocalDayKey(int unixSeconds, TimeZone tz) {
        if (unixSeconds <= 0) return Integer.MIN_VALUE;
        TimeZone effective = tz != null ? tz : TimeZone.getDefault();
        long ms = unixSeconds * 1000L;
        return (int) Math.floorDiv(ms + effective.getOffset(ms), 86_400_000L);
    }

    /**
     * Restores the pristine {@code rawFullSnapshot} in-place into {@code liveList} before
     * Telegram mutates {@code ChatActivity.messages} (or before leaving {@code MODE_HIDE}).
     *
     * <p>If external code cleared {@code liveList} (e.g. {@code clearChatData}), stale snapshots
     * are discarded instead of resurrecting cleared messages. If external code removed individual
     * visible items (e.g. Thanos delete animation), those removals are synced into
     * {@code rawFullSnapshot} before restoring.</p>
     *
     * @return {@code true} if {@code rawFullSnapshot} was restored into {@code liveList}
     */
    public static <T> boolean prepareForTelegramMutation(List<T> liveList, FeedViewState<T> state) {
        if (liveList == null || state == null || !state.prunedActive || state.rawFullSnapshot == null) {
            return false;
        }

        if (sameIdentityContents(liveList, state.visibleSnapshot)) {
            replaceContentsInPlace(liveList, state.rawFullSnapshot);
            return true;
        }

        // External clearChatData() / clearHistory() cleared the list while we had visible items
        if (liveList.isEmpty() && state.visibleSnapshot != null && !state.visibleSnapshot.isEmpty()) {
            state.clearSnapshots();
            state.resetPaginationGuard();
            state.lastVisibleRealCount = 0;
            return false;
        }

        // External code added or removed items directly on liveList: reconcile delta into rawFullSnapshot
        syncExternalDeltaIntoRaw(liveList, state);
        replaceContentsInPlace(liveList, state.rawFullSnapshot);
        return true;
    }

    /**
     * Captures the current full {@code liveList} into {@code state.rawFullSnapshot}, builds the
     * pruned visible view (hiding matched real messages &amp; stripping orphan date headers), and
     * swaps it in-place into {@code liveList}.
     *
     * @param rawWasSwappedIn {@code true} if {@link #prepareForTelegramMutation} restored
     *                        {@code rawFullSnapshot} before the notification ran
     */
    public static <T> PruneResult applyHideView(
            List<T> liveList,
            FeedViewState<T> state,
            ItemInspector<T> inspector,
            HidePredicate<T> predicate,
            boolean rulesChanged,
            boolean rawWasSwappedIn,
            int maxEmptyPages,
            TimeZone tz) {
        if (liveList == null || state == null || inspector == null || predicate == null) {
            return new PruneResult(false, 0, 0, false);
        }

        // Ultra-fast path: notification didn't touch liveList and rules didn't change -> swap
        // cached visibleSnapshot right back without re-evaluating or calling notifyDataSetChanged.
        if (rawWasSwappedIn
                && !rulesChanged
                && state.prunedActive
                && state.rawFullSnapshot != null
                && state.visibleSnapshot != null
                && sameIdentityContents(liveList, state.rawFullSnapshot)) {
            replaceContentsInPlace(liveList, state.visibleSnapshot);
            return new PruneResult(false, 0, state.lastVisibleRealCount, false);
        }

        if (rulesChanged) {
            state.resetPaginationGuard();
        }

        // If we did NOT swap raw in before (e.g. unexpected notification or manual force reconcile)
        // and we are still holding a pruned view, reconcile liveList back to full first.
        if (!rawWasSwappedIn && state.prunedActive && state.rawFullSnapshot != null) {
            if (!rulesChanged && sameIdentityContents(liveList, state.visibleSnapshot)) {
                return new PruneResult(false, 0, state.lastVisibleRealCount, false);
            }
            prepareForTelegramMutation(liveList, state);
        }

        boolean wasPruned = state.prunedActive;
        int n = liveList.size();
        if (n == 0) {
            state.clearSnapshots();
            state.lastVisibleRealCount = 0;
            return new PruneResult(wasPruned, 0, 0, false);
        }

        // Pass 1: filter matched real messages and collect pagination bounds from full list
        int removedCount = 0;
        int visibleRealCount = 0;
        int minPosIdInFull = Integer.MAX_VALUE;
        ArrayList<T> afterRealPrune = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            T item = liveList.get(i);
            if (item == null) continue;
            ItemKind kind = inspector.getKind(item);
            if (kind == ItemKind.REAL_MESSAGE) {
                int msgId = inspector.getMessageId(item);
                if (msgId > 0 && msgId < minPosIdInFull) {
                    minPosIdInFull = msgId;
                }
                if (predicate.shouldHide(item)) {
                    removedCount++;
                    continue;
                }
                visibleRealCount++;
            }
            afterRealPrune.add(item);
        }

        // Pass 2: strip orphan Date Headers (days with zero remaining visible real messages)
        ArrayList<T> visible = new ArrayList<>(afterRealPrune.size());
        stripOrphanDateHeaders(afterRealPrune, visible, inspector, tz);

        boolean nowPruned = visible.size() < n;
        boolean needsAdapterSync;
        if (nowPruned) {
            state.rawFullSnapshot = new ArrayList<>(liveList);
            state.visibleSnapshot = visible;
            state.prunedActive = true;
            replaceContentsInPlace(liveList, visible);
            // Whenever liveList was mutated or rules changed while pruned, Telegram's adapter row
            // counts / pending notifyItemRangeInserted ops reflect rawFullSnapshot, so we MUST
            // sync adapter via notifyDataSetChanged(false) to match visibleSnapshot.
            needsAdapterSync = true;
        } else {
            state.clearSnapshots();
            needsAdapterSync = wasPruned;
        }

        // Update consecutive all-hidden history pagination guard
        boolean shouldCap = false;
        int effectiveMax = Math.max(1, maxEmptyPages);
        if (visibleRealCount > state.lastVisibleRealCount) {
            state.consecutiveEmptyPrunes = 0;
            state.lastVisibleRealCount = visibleRealCount;
            if (minPosIdInFull < Integer.MAX_VALUE
                    && (state.oldestPositiveIdSeen == 0 || minPosIdInFull < state.oldestPositiveIdSeen)) {
                state.oldestPositiveIdSeen = minPosIdInFull;
            }
        } else if (removedCount > 0 && minPosIdInFull < Integer.MAX_VALUE) {
            boolean advancedOlder = state.oldestPositiveIdSeen == 0
                    || minPosIdInFull < state.oldestPositiveIdSeen;
            if (advancedOlder) {
                state.oldestPositiveIdSeen = minPosIdInFull;
                state.consecutiveEmptyPrunes++;
                if (state.consecutiveEmptyPrunes >= effectiveMax) {
                    shouldCap = true;
                }
            }
            state.lastVisibleRealCount = visibleRealCount;
        } else {
            state.lastVisibleRealCount = visibleRealCount;
            if (minPosIdInFull < Integer.MAX_VALUE
                    && (state.oldestPositiveIdSeen == 0 || minPosIdInFull < state.oldestPositiveIdSeen)) {
                state.oldestPositiveIdSeen = minPosIdInFull;
            }
        }

        return new PruneResult(needsAdapterSync, removedCount, visibleRealCount, shouldCap);
    }

    /**
     * Fast path for notifications that did not modify {@code liveList}: if {@code liveList}
     * is still identity-equal to {@code rawFullSnapshot}, swaps the cached {@code visibleSnapshot}
     * back in-place and returns {@code true} without re-evaluating filters or notifying the adapter.
     */
    public static <T> boolean restorePrunedViewIfRawUnchanged(List<T> liveList, FeedViewState<T> state) {
        if (liveList == null || state == null || !state.prunedActive
                || state.rawFullSnapshot == null || state.visibleSnapshot == null) {
            return false;
        }
        if (!sameIdentityContents(liveList, state.rawFullSnapshot)) {
            return false;
        }
        replaceContentsInPlace(liveList, state.visibleSnapshot);
        return true;
    }

    /**
     * Restores the full unpruned list in-place (called when switching out of {@code MODE_HIDE}
     * to {@code MODE_COMPACT}, {@code MODE_BLUR}, or turning filters off).
     *
     * @param rawAlreadyRestored {@code true} if {@link #prepareForTelegramMutation} already
     *                           restored {@code rawFullSnapshot} into {@code liveList}
     */
    public static <T> PruneResult restoreFullView(
            List<T> liveList,
            FeedViewState<T> state,
            ItemInspector<T> inspector,
            boolean rawAlreadyRestored) {
        if (liveList == null || state == null) {
            return new PruneResult(false, 0, 0, false);
        }
        boolean restored = rawAlreadyRestored || prepareForTelegramMutation(liveList, state);
        state.clearSnapshots();
        state.resetPaginationGuard();

        int realCount = 0;
        if (inspector != null) {
            for (int i = 0, n = liveList.size(); i < n; i++) {
                T item = liveList.get(i);
                if (item != null && inspector.getKind(item) == ItemKind.REAL_MESSAGE) {
                    realCount++;
                }
            }
        }
        state.lastVisibleRealCount = realCount;
        return new PruneResult(restored, 0, realCount, false);
    }

    /** Identity equality check comparing two lists element-by-element using {@code ==}. */
    public static <T> boolean sameIdentityContents(List<T> a, List<T> b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        int n = a.size();
        if (n != b.size()) return false;
        for (int i = 0; i < n; i++) {
            if (a.get(i) != b.get(i)) return false;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private static <T> void stripOrphanDateHeaders(
            List<T> source,
            List<T> out,
            ItemInspector<T> inspector,
            TimeZone tz) {
        // Track which local days actually have >= 1 kept REAL_MESSAGE preceding a DATE_HEADER
        int openDay = Integer.MIN_VALUE;
        Set<Integer> emittedDays = null;

        for (int i = 0, n = source.size(); i < n; i++) {
            T item = source.get(i);
            ItemKind kind = inspector.getKind(item);
            if (kind == ItemKind.REAL_MESSAGE) {
                int day = computeLocalDayKey(inspector.getDateSeconds(item), tz);
                if (day != Integer.MIN_VALUE) {
                    openDay = day;
                }
                out.add(item);
            } else if (kind == ItemKind.DATE_HEADER) {
                int hDay = computeLocalDayKey(inspector.getDateSeconds(item), tz);
                boolean alreadyEmitted = emittedDays != null && emittedDays.contains(hDay);
                if (openDay != Integer.MIN_VALUE && hDay == openDay && !alreadyEmitted) {
                    out.add(item);
                    if (emittedDays == null) emittedDays = new HashSet<>();
                    emittedDays.add(hDay);
                    openDay = Integer.MIN_VALUE;
                }
            } else {
                // SPECIAL_SYSTEM (unread divider, etc.) — preserve untouched
                out.add(item);
            }
        }
    }

    private static <T> void syncExternalDeltaIntoRaw(List<T> liveList, FeedViewState<T> state) {
        ArrayList<T> raw = state.rawFullSnapshot;
        ArrayList<T> vis = state.visibleSnapshot;
        if (raw == null || vis == null) return;

        Set<T> liveSet = Collections.newSetFromMap(new IdentityHashMap<>(liveList.size() + 4));
        liveSet.addAll(liveList);

        // Remove items that were visible in vis but removed externally from liveList
        Set<T> removedFromVis = null;
        for (int i = 0, n = vis.size(); i < n; i++) {
            T item = vis.get(i);
            if (!liveSet.contains(item)) {
                if (removedFromVis == null) {
                    removedFromVis = Collections.newSetFromMap(new IdentityHashMap<>());
                }
                removedFromVis.add(item);
            }
        }
        if (removedFromVis != null && !removedFromVis.isEmpty()) {
            ArrayList<T> updatedRaw = new ArrayList<>(raw.size());
            for (int i = 0, n = raw.size(); i < n; i++) {
                T item = raw.get(i);
                if (!removedFromVis.contains(item)) {
                    updatedRaw.add(item);
                }
            }
            raw = updatedRaw;
        }

        // Preserve any brand-new items inserted externally into liveList that weren't in raw
        Set<T> rawSet = Collections.newSetFromMap(new IdentityHashMap<>(raw.size() + 4));
        rawSet.addAll(raw);
        for (int i = 0, n = liveList.size(); i < n; i++) {
            T item = liveList.get(i);
            if (!rawSet.contains(item)) {
                raw.add(Math.min(i, raw.size()), item);
                rawSet.add(item);
            }
        }
        state.rawFullSnapshot = raw;
    }

    private static <T> void replaceContentsInPlace(List<T> target, List<T> source) {
        target.clear();
        if (source != null && !source.isEmpty()) {
            target.addAll(source);
        }
    }
}
