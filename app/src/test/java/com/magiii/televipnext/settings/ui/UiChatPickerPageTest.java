package com.magiii.televipnext.settings.ui;

import com.magiii.televipnext.virtuals.messenger.LocalDialogCatalog;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UiChatPickerPageTest {

    @Test
    public void localDialogCatalogParsesAndNormalizesDialogIds() {
        assertEquals(Long.valueOf(123456L), LocalDialogCatalog.parseManualDialogId("123456"));
        assertEquals(Long.valueOf(123456L), LocalDialogCatalog.parseManualDialogId(" #123456 "));
        assertEquals(Long.valueOf(-987654L), LocalDialogCatalog.parseManualDialogId("-987654"));
        assertEquals(Long.valueOf(-1234567890L), LocalDialogCatalog.parseManualDialogId("-1001234567890"));
        assertNull(LocalDialogCatalog.parseManualDialogId("0"));
        assertNull(LocalDialogCatalog.parseManualDialogId("@username"));
        assertNull(LocalDialogCatalog.parseManualDialogId(""));
        assertNull(LocalDialogCatalog.parseManualDialogId(null));

        assertEquals(0L, LocalDialogCatalog.normalizePeerId(0L));
        assertEquals(555L, LocalDialogCatalog.normalizePeerId(555L));
        assertEquals(555L, LocalDialogCatalog.normalizePeerId(-555L));
        assertEquals(1234567890L, LocalDialogCatalog.normalizePeerId(-1001234567890L));
    }

    @Test
    public void forMapAdapterTracksSelectionCountAndTrimsTitles() {
        Map<Long, String> map = new LinkedHashMap<>();
        UiChatPickerPage.SelectionAdapter adapter = UiChatPickerPage.forMap(map);

        assertEquals(0, adapter.getSelectedCount());
        assertFalse(adapter.isSelected(-555L));

        adapter.setSelected(-555L, "  Dev Channel  ", true);
        assertEquals(1, adapter.getSelectedCount());
        assertTrue(adapter.isSelected(-555L));
        assertEquals("Dev Channel", adapter.getSelectedSnapshot().get(-555L));

        adapter.setSelected(0L, "Ignored", true);
        assertEquals(1, adapter.getSelectedCount());

        adapter.setSelected(42L, "   ", true);
        assertEquals(2, adapter.getSelectedCount());
        assertEquals("Chat 42", adapter.getSelectedSnapshot().get(42L));

        adapter.setSelected(-555L, "Dev Channel", false);
        assertEquals(1, adapter.getSelectedCount());
        assertFalse(adapter.isSelected(-555L));
    }
}
