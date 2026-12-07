package com.magiii.televipnext.Configs;

import com.magiii.televipnext.features.filters.MessageFilterConfig;
import com.magiii.televipnext.features.messages.DeletedMessagesConfig;
import com.magiii.televipnext.features.other.LocalFolderOrder;
import com.magiii.televipnext.features.other.LocalPinnedChats;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.vault.VaultModels;
import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Runtime bridge connecting the pure {@code vault} package with account-scoped personal state
 * ({@link LocalPinnedChats}, {@link LocalFolderOrder}, {@link DeletedMessagesConfig} exclusions,
 * and {@link MessageFilterConfig} shadow-bans/whitelisted chats) as well as Telegram account owner
 * metadata. Keeping this bridge outside {@code com.magiii.televipnext.vault} preserves strict
 * package layering and zero feature imports in {@code vault}.
 */
public final class VaultAccountStateBridge {

    public static final class OwnerInfo {
        public final long userId;
        public final String displayLabel;

        public OwnerInfo(long userId, String displayLabel) {
            this.userId = Math.max(0L, userId);
            this.displayLabel = displayLabel != null ? displayLabel.trim() : "";
        }

        public String formattedSummary() {
            if (!displayLabel.isEmpty() && userId > 0L) {
                return displayLabel + " (ID " + userId + ")";
            }
            if (!displayLabel.isEmpty()) {
                return displayLabel;
            }
            return userId > 0L ? ("ID " + userId) : "";
        }
    }

    public static final class ApplyOutcome {
        public final int itemsApplied;
        public final boolean needsRestart;

        public ApplyOutcome(int itemsApplied, boolean needsRestart) {
            this.itemsApplied = itemsApplied;
            this.needsRestart = needsRestart;
        }
    }

    private VaultAccountStateBridge() {}

    /**
     * Resolves the Telegram user ID and human-readable display label (name / {@code @username})
     * for {@code account} to tag Vault backups and warn if restored into a different account.
     */
    public static OwnerInfo resolveOwnerInfo(int account) {
        long userId = 0L;
        String label = "";
        try {
            UserConfig uc = UserConfig.getInstance(account);
            if (uc != null) {
                try {
                    userId = uc.getClientUserId();
                } catch (Throwable ignored) {}
                TLRPC.User user = uc.getCurrentUser();
                Object rawUser = user != null ? user.getUser() : null;
                if (rawUser != null) {
                    if (userId <= 0L) {
                        userId = readMappedLong(rawUser, "TLRPC$User", "id");
                    }
                    String username = readMappedString(rawUser, "TLRPC$User", "username");
                    String first = readMappedString(rawUser, "TLRPC$User", "first_name");
                    String last = readMappedString(rawUser, "TLRPC$User", "last_name");
                    String fullName = (first + " " + last).trim();
                    if (!username.isEmpty() && !fullName.isEmpty()) {
                        label = fullName + " (@" + username + ")";
                    } else if (!username.isEmpty()) {
                        label = "@" + username;
                    } else {
                        label = fullName;
                    }
                }
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
        return new OwnerInfo(userId, label);
    }

    /**
     * Captures all account-scoped state for {@code account} into an immutable {@link VaultModels.AccountState}.
     */
    public static VaultModels.AccountState captureForAccount(int account) {
        List<Long> pins = LocalPinnedChats.getLocalPinnedDialogIds(account);
        int allIdx = LocalFolderOrder.getLocalAllChatsIndex(account);
        Map<Long, String> excluded = DeletedMessagesConfig.getExcludedDialogs();

        MessageFilterConfig.State filterState = MessageFilterConfig.getState();
        List<VaultModels.ShadowBanItem> bans = new ArrayList<>();
        if (filterState.shadowBans != null) {
            for (MessageFilterConfig.ShadowBanEntry b : filterState.shadowBans) {
                if (b != null && b.peerId > 0L) {
                    bans.add(new VaultModels.ShadowBanItem(b.peerId, b.username, b.displayName));
                }
            }
        }

        List<VaultModels.ChatRefItem> whitelist = new ArrayList<>();
        if (filterState.whitelistedChats != null) {
            for (MessageFilterConfig.ChatRef c : filterState.whitelistedChats) {
                if (c != null && c.id != 0L) {
                    whitelist.add(new VaultModels.ChatRefItem(c.id, c.title));
                }
            }
        }

        return new VaultModels.AccountState(pins, allIdx > 0 ? allIdx : -1, excluded, bans, whitelist);
    }

    /**
     * Applies an imported {@link VaultModels.AccountState} into {@code targetAccount}, automatically
     * remapping per-account local pins and folder order onto {@code targetAccount}'s slot and merging
     * per-chat/per-user lists without clobbering existing entries.
     */
    public static ApplyOutcome applyForAccount(int targetAccount, VaultModels.AccountState state) {
        if (state == null || state.isEmpty()) {
            return new ApplyOutcome(0, false);
        }
        int applied = 0;
        boolean needsRestart = false;

        if (!state.localPinnedDialogs.isEmpty()) {
            LinkedHashSet<Long> mergedPins = new LinkedHashSet<>();
            for (Long id : state.localPinnedDialogs) {
                if (id != null && id != 0L) mergedPins.add(id);
            }
            for (Long existingId : LocalPinnedChats.getLocalPinnedDialogIds(targetAccount)) {
                if (existingId != null && existingId != 0L) mergedPins.add(existingId);
            }
            LocalPinnedChats.setLocalPinnedDialogIds(targetAccount, new ArrayList<>(mergedPins));
            applied += state.localPinnedDialogs.size();
            needsRestart = true;
        }

        if (state.localAllChatsIndex > 0) {
            LocalFolderOrder.setLocalAllChatsIndex(targetAccount, state.localAllChatsIndex);
            applied++;
            needsRestart = true;
        }

        if (!state.deletedExcludedChats.isEmpty()) {
            Map<Long, String> mergedExcluded = new LinkedHashMap<>(DeletedMessagesConfig.getExcludedDialogs());
            for (Map.Entry<Long, String> e : state.deletedExcludedChats.entrySet()) {
                if (e.getKey() != null && e.getKey() != 0L) {
                    mergedExcluded.put(e.getKey(), e.getValue());
                    applied++;
                }
            }
            DeletedMessagesConfig.saveExcludedDialogs(mergedExcluded);
        }

        if (!state.filterShadowBans.isEmpty() || !state.filterWhitelistedChats.isEmpty()) {
            MessageFilterConfig.State filterCopy = MessageFilterConfig.getMutableCopy();
            boolean filterChanged = false;

            if (!state.filterShadowBans.isEmpty()) {
                Map<Long, MessageFilterConfig.ShadowBanEntry> byPeer = new LinkedHashMap<>();
                for (MessageFilterConfig.ShadowBanEntry b : filterCopy.shadowBans) {
                    if (b != null && b.peerId > 0L) {
                        byPeer.put(b.peerId, b);
                    }
                }
                for (VaultModels.ShadowBanItem item : state.filterShadowBans) {
                    if (item == null || item.peerId <= 0L) continue;
                    byPeer.put(item.peerId, new MessageFilterConfig.ShadowBanEntry(
                            item.peerId,
                            item.username.isEmpty() ? null : item.username,
                            item.displayName.isEmpty() ? null : item.displayName));
                    applied++;
                    filterChanged = true;
                }
                filterCopy.shadowBans = new ArrayList<>(byPeer.values());
            }

            if (!state.filterWhitelistedChats.isEmpty()) {
                Map<Long, MessageFilterConfig.ChatRef> byChat = new LinkedHashMap<>();
                for (MessageFilterConfig.ChatRef c : filterCopy.whitelistedChats) {
                    if (c != null && c.id != 0L) {
                        byChat.put(c.id, c);
                    }
                }
                for (VaultModels.ChatRefItem item : state.filterWhitelistedChats) {
                    if (item == null || item.dialogId == 0L) continue;
                    byChat.put(item.dialogId, new MessageFilterConfig.ChatRef(
                            item.dialogId,
                            item.title.isEmpty() ? null : item.title));
                    applied++;
                    filterChanged = true;
                }
                filterCopy.whitelistedChats = new ArrayList<>(byChat.values());
            }

            if (filterChanged) {
                MessageFilterConfig.saveState(filterCopy);
            }
        }

        return new ApplyOutcome(applied, needsRestart);
    }

    private static String readMappedString(Object obj, String classKey, String fieldKey) {
        if (obj == null) return "";
        try {
            String mapped = Obfuscate.getFieldName(classKey, fieldKey);
            if (mapped != null && ReflectHelper.findFieldIfExists(obj.getClass(), mapped) != null) {
                Object v = ReflectHelper.getObjectField(obj, mapped);
                if (v instanceof String) return ((String) v).trim();
            }
            if (!fieldKey.equals(mapped) && ReflectHelper.findFieldIfExists(obj.getClass(), fieldKey) != null) {
                Object v = ReflectHelper.getObjectField(obj, fieldKey);
                if (v instanceof String) return ((String) v).trim();
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static long readMappedLong(Object obj, String classKey, String fieldKey) {
        if (obj == null) return 0L;
        try {
            String mapped = Obfuscate.getFieldName(classKey, fieldKey);
            if (mapped != null && ReflectHelper.findFieldIfExists(obj.getClass(), mapped) != null) {
                return ReflectHelper.getLongField(obj, mapped);
            }
            if (!fieldKey.equals(mapped) && ReflectHelper.findFieldIfExists(obj.getClass(), fieldKey) != null) {
                return ReflectHelper.getLongField(obj, fieldKey);
            }
        } catch (Throwable ignored) {}
        return 0L;
    }
}
