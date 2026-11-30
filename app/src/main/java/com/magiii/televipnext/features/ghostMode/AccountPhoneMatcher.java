package com.magiii.televipnext.features.ghostMode;

import android.text.TextUtils;

import com.magiii.televipnext.virtuals.messenger.UserConfig;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.virtuals.ui.ProfileActivity;

/**
 * Matches phone numbers and profile ownership against signed-in Telegram accounts
 * without mutating TLRPC$User#phone.
 */
final class AccountPhoneMatcher {

    private static final int MIN_PHONE_DIGITS = 4;
    private static final int MAX_ACCOUNTS = 8;

    private AccountPhoneMatcher() {
    }

    interface AccountPredicate {
        boolean test(UserConfig uc) throws Throwable;
    }

    static boolean anyAccountMatches(AccountPredicate predicate) {
        try {
            int selected = UserConfig.getSelectedAccount();
            for (int acc = -1; acc < MAX_ACCOUNTS; acc++) {
                int idx = acc == -1 ? selected : acc;
                if (idx < 0 || (acc >= 0 && idx == selected)) continue;
                try {
                    UserConfig uc = UserConfig.getInstance(idx);
                    if (uc == null || uc.get_UserConfig() == null) continue;
                    if (predicate.test(uc)) {
                        return true;
                    }
                } catch (IndexOutOfBoundsException e) {
                    if (acc >= 0) break;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static boolean isOwnProfile(Object profileObj) {
        try {
            long userId = new ProfileActivity(profileObj).getUserId();
            if (userId == 0L) return false;
            try {
                UserConfig ownUc = new ProfileActivity(profileObj).getBaseFragment().getUserConfig();
                if (ownUc != null && ownUc.get_UserConfig() != null) {
                    long clientId = ownUc.getClientUserId();
                    if (clientId != 0L) {
                        return userId == clientId;
                    }
                }
            } catch (Throwable ignored) {
            }
            return anyAccountMatches(uc -> userId == uc.getClientUserId());
        } catch (Throwable ignored) {
        }
        return false;
    }

    static boolean isCurrentUserPhone(CharSequence candidate) {
        String candDigits = extractDigits(candidate);
        if (candDigits.length() < MIN_PHONE_DIGITS) return false;
        return anyAccountMatches(uc -> {
            TLRPC.User u = uc.getCurrentUser();
            if (u == null || u.getUser() == null) return false;
            String userDigits = extractDigits(u.getPhone());
            return !userDigits.isEmpty() && candDigits.equals(userDigits);
        });
    }

    static boolean isPhoneForUser(String phonePart, Object userObj) {
        if (TextUtils.isEmpty(phonePart)) return false;
        String partDigits = extractDigits(phonePart);
        if (userObj != null) {
            try {
                String userPhone = new TLRPC.User(userObj).getPhone();
                String userDigits = extractDigits(userPhone);
                if (!userDigits.isEmpty() && partDigits.equals(userDigits)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return phonePart.startsWith("+") && partDigits.length() >= MIN_PHONE_DIGITS;
    }

    static String extractDigits(CharSequence cs) {
        if (cs == null || cs.length() == 0) return "";
        StringBuilder sb = new StringBuilder(cs.length());
        for (int i = 0; i < cs.length(); i++) {
            char c = cs.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
