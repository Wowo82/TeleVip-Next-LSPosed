package com.magiii.televipnext.features.otherFeatures;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EditOnlineTextViewTest {

    @Test
    public void decideStatusResolutionHandlesAllUserStatusVariants() {
        long now = 1_796_480_000L;

        // Explicit offline with valid was_online timestamp formats via formatDateOnline
        assertEquals(EditOnlineTextView.STATUS_USE_DATE_ONLINE,
                EditOnlineTextView.decideStatusResolution("TL_userStatusOffline", (int) (now - 300), now));
        assertEquals(EditOnlineTextView.STATUS_USE_OFFLINE_FALLBACK,
                EditOnlineTextView.decideStatusResolution("TL_userStatusOffline", 0, now));

        // Expired online status falls through to formatDateOnline; active online uses offline fallback
        assertEquals(EditOnlineTextView.STATUS_USE_DATE_ONLINE,
                EditOnlineTextView.decideStatusResolution("TL_userStatusOnline", (int) (now - 60), now));
        assertEquals(EditOnlineTextView.STATUS_USE_OFFLINE_FALLBACK,
                EditOnlineTextView.decideStatusResolution("TL_userStatusOnline", (int) (now + 300), now));

        // Privacy-bucketed statuses delegate to LocaleController.formatUserStatus
        assertEquals(EditOnlineTextView.STATUS_USE_FORMAT_USER_STATUS,
                EditOnlineTextView.decideStatusResolution("TL_userStatusRecently", 0, now));
        assertEquals(EditOnlineTextView.STATUS_USE_FORMAT_USER_STATUS,
                EditOnlineTextView.decideStatusResolution("TL_userStatusLastWeek", 0, now));
        assertEquals(EditOnlineTextView.STATUS_USE_FORMAT_USER_STATUS,
                EditOnlineTextView.decideStatusResolution("TL_userStatusLastMonth", 0, now));
        assertEquals(EditOnlineTextView.STATUS_USE_FORMAT_USER_STATUS,
                EditOnlineTextView.decideStatusResolution("TL_userStatusEmpty", 0, now));

        // Null / unknown status falls back safely
        assertEquals(EditOnlineTextView.STATUS_USE_OFFLINE_FALLBACK,
                EditOnlineTextView.decideStatusResolution(null, 0, now));
        assertEquals(EditOnlineTextView.STATUS_USE_OFFLINE_FALLBACK,
                EditOnlineTextView.decideStatusResolution("", 0, now));
        assertEquals(EditOnlineTextView.STATUS_USE_OFFLINE_FALLBACK,
                EditOnlineTextView.decideStatusResolution("TL_userStatusUnknown", 0, now));
    }
}
