package com.magiii.televipnext.features.otherFeatures;

import android.content.Context;
import android.view.View;

import com.magiii.televipnext.language.Keys;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ShowProfileIdDcTest {

    public static class DummySimpleTextView extends View {
        public DummySimpleTextView(Context context) {
            super(context);
        }

        public CharSequence getText() {
            return "";
        }

        public boolean k(CharSequence text) {
            return true;
        }
    }

    @Test
    public void formatTitleId_matchesNagramXfStyleWithoutMinus100() {
        assertEquals("6298774840", ShowProfileIdDc.formatTitleId(6298774840L, 0L));
        assertEquals("5716741926", ShowProfileIdDc.formatTitleId(0L, 5716741926L));
        assertEquals("123456789", ShowProfileIdDc.formatTitleId(0L, 123456789L));
        assertEquals("", ShowProfileIdDc.formatTitleId(0L, 0L));
    }

    @Test
    public void formatRawCopyId_returnsBotApiOrUserId() {
        assertEquals("6298774840", ShowProfileIdDc.formatRawCopyId(6298774840L, 0L, false));
        assertEquals("-1005716741926", ShowProfileIdDc.formatRawCopyId(0L, 5716741926L, false));
        assertEquals("-123456789", ShowProfileIdDc.formatRawCopyId(0L, 123456789L, true));
        assertEquals("", ShowProfileIdDc.formatRawCopyId(0L, 0L, false));
    }

    @Test
    public void formatDcLine_matchesNagramXfDataCenters() {
        assertEquals("DC1 Pluto, Miami", ShowProfileIdDc.formatDcLine(1));
        assertEquals("DC2 Venus, Amsterdam", ShowProfileIdDc.formatDcLine(2));
        assertEquals("DC3 Aurora, Miami", ShowProfileIdDc.formatDcLine(3));
        assertEquals("DC4 Vesta, Amsterdam", ShowProfileIdDc.formatDcLine(4));
        assertEquals("DC5 Flora, Singapore", ShowProfileIdDc.formatDcLine(5));
        assertEquals("DC203", ShowProfileIdDc.formatDcLine(203));
        assertEquals("ID", ShowProfileIdDc.formatDcLine(0));
        assertEquals("ID", ShowProfileIdDc.formatDcLine(-1));
    }

    @Test
    public void formatApproxDateShort_matchesFullYearUtcFormat() {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.set(2023, Calendar.AUGUST, 6, 17, 23, 0);
        assertEquals("~ 06.08.2023 at 17:23", ShowProfileIdDc.formatApproxDateShort(cal.getTimeInMillis()));

        cal.set(2001, Calendar.JANUARY, 1, 0, 0, 0);
        assertEquals("~ 01.01.2001 at 00:00", ShowProfileIdDc.formatApproxDateShort(cal.getTimeInMillis()));

        cal.set(2025, Calendar.SEPTEMBER, 25, 0, 0, 0);
        assertEquals("~ 25.09.2025 at 00:00", ShowProfileIdDc.formatApproxDateShort(cal.getTimeInMillis()));
    }

    @Test
    public void formatChatJoinDate_includesFullDateYearAndTime() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Calendar cal = Calendar.getInstance(utc);
        cal.set(2026, Calendar.NOVEMBER, 7, 12, 34, 0);
        long sec = cal.getTimeInMillis() / 1000L;
        assertEquals("07.11.2026 at 12:34", ShowProfileIdDc.formatChatJoinDate(sec, Locale.US, utc));
        assertEquals("07.11.2026, 12:34", ShowProfileIdDc.formatChatJoinDate(sec, Locale.forLanguageTag("vi"), utc));
    }

    @Test
    public void resolveChatHintKey_distinguishesCreatorLeftAndJoined() {
        assertEquals(Keys.ProfileCreatedChatSelfHint, ShowProfileIdDc.resolveChatHintKey(true, false));
        assertEquals(Keys.ProfileCreatedChatSelfHint, ShowProfileIdDc.resolveChatHintKey(true, true));
        assertEquals(Keys.ProfileCreatedChatHint, ShowProfileIdDc.resolveChatHintKey(false, true));
        assertEquals(Keys.ProfileJoinedChatHint, ShowProfileIdDc.resolveChatHintKey(false, false));
    }

    @Test
    public void stripNativeDcText_handlesStandaloneAndSuffixedStrings() {
        assertEquals("", ShowProfileIdDc.stripNativeDcText("DC: 5"));
        assertEquals("", ShowProfileIdDc.stripNativeDcText("  DC: 2  "));
        assertEquals("Uploaded May 28", ShowProfileIdDc.stripNativeDcText("Uploaded May 28 , DC: 5"));
        assertEquals("Uploaded May 28", ShowProfileIdDc.stripNativeDcText("Uploaded May 28, DC: 5"));
        assertEquals("Creator: Alice", ShowProfileIdDc.stripNativeDcText("Creator: Alice · DC: 4"));
        assertNull(ShowProfileIdDc.stripNativeDcText("online"));
        assertNull(ShowProfileIdDc.stripNativeDcText("Uploaded May 28"));
        assertNull(ShowProfileIdDc.stripNativeDcText(null));
    }

    @SuppressWarnings("unused")
    private static final class DummyTurritProfileRows {
        int phoneRow = 1;
        int usernameRow = 2;
        int tuIdRow = 3;
        int tuDCRow = 4;
        int notificationsRow = 5;
        int infoSectionRow = 6;
        int unusedRow = -1;
        int rowCount = 7;
    }

    @Test
    public void removeRowField_clearsTargetAndCompactsSubsequentRows() throws Exception {
        DummyTurritProfileRows dummy = new DummyTurritProfileRows();
        Field[] allRows = ShowProfileIdDc.resolveUnobfuscatedProfileRowFields(DummyTurritProfileRows.class);
        Field dcField = DummyTurritProfileRows.class.getDeclaredField("tuDCRow");
        Field rcField = DummyTurritProfileRows.class.getDeclaredField("rowCount");
        dcField.setAccessible(true);
        rcField.setAccessible(true);

        int removed = ShowProfileIdDc.removeRowField(dummy, dcField, allRows, rcField, dummy.rowCount);
        assertEquals(4, removed);
        assertEquals(1, dummy.phoneRow);
        assertEquals(2, dummy.usernameRow);
        assertEquals(3, dummy.tuIdRow);
        assertEquals(-1, dummy.tuDCRow);
        assertEquals(4, dummy.notificationsRow);
        assertEquals(5, dummy.infoSectionRow);
        assertEquals(-1, dummy.unusedRow);
        assertEquals(6, dummy.rowCount);

        // Calling again after removal is a safe no-op
        assertEquals(-1, ShowProfileIdDc.removeRowField(dummy, dcField, allRows, rcField, dummy.rowCount));
        assertEquals(6, dummy.rowCount);
    }

    @Test
    public void findCharSeqAccessors_ignoresInheritedViewContentDescription() {
        Method[] accessors = ShowProfileIdDc.findCharSeqAccessors(DummySimpleTextView.class);
        assertNotNull(accessors[0]);
        assertNotNull(accessors[1]);
        assertEquals("getText", accessors[0].getName());
        assertEquals("k", accessors[1].getName());
    }

    @SuppressWarnings("unused")
    private static final class DummyUnobfuscatedProfileActivity {
        private int rowCount;
        private int phoneRow;
        private int idDcRow;
        private int emptyRow2;
        private int infoHeaderRowEmpty;
        private int helpSectionCell;
        private int botPermissionsHeader;
        private int botPermissionBiometry;
        private int botPermissionsDivider;
        private int botPermissionEmojiStatusReqId;
        private int lastMeasuredContentWidth;
        private int savedScrollPosition;
        private static int staticRow;
        private String notAnIntRow;
    }

    @Test
    public void resolveUnobfuscatedProfileRowFields_matchesProfileRowsAndExcludesNonRows() {
        Field[] fields = ShowProfileIdDc.resolveUnobfuscatedProfileRowFields(DummyUnobfuscatedProfileActivity.class);
        Set<String> names = new HashSet<>();
        for (Field f : fields) {
            names.add(f.getName());
        }
        assertTrue(names.contains("phoneRow"));
        assertTrue(names.contains("idDcRow"));
        assertTrue(names.contains("emptyRow2"));
        assertTrue(names.contains("infoHeaderRowEmpty"));
        assertTrue(names.contains("helpSectionCell"));
        assertTrue(names.contains("botPermissionsHeader"));
        assertTrue(names.contains("botPermissionBiometry"));
        assertTrue(names.contains("botPermissionsDivider"));

        assertFalse(names.contains("rowCount"));
        assertFalse(names.contains("botPermissionEmojiStatusReqId"));
        assertFalse(names.contains("lastMeasuredContentWidth"));
        assertFalse(names.contains("savedScrollPosition"));
        assertFalse(names.contains("staticRow"));
        assertFalse(names.contains("notAnIntRow"));
        assertEquals(8, names.size());
    }
}
