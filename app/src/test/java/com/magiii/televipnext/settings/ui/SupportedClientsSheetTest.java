package com.magiii.televipnext.settings.ui;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SupportedClientsSheetTest {

    @Test
    public void collectClientRows_withoutContextMarksOnlyCurrentHostAsInstalled() {
        List<SupportedClientsSheet.ClientRowSpec> official = SupportedClientsSheet.collectClientRows(
                null, "org.telegram.messenger", true);
        List<SupportedClientsSheet.ClientRowSpec> thirdParty = SupportedClientsSheet.collectClientRows(
                null, "org.telegram.messenger", false);

        assertEquals(3, official.size());
        assertTrue(official.get(0).active);
        assertTrue(official.get(0).isInstalled());
        assertFalse(official.get(1).active);
        assertFalse(official.get(1).isInstalled());

        assertEquals(15, thirdParty.size());
        assertEquals(1, SupportedClientsSheet.countInstalled(official, thirdParty));
        assertEquals(1, SupportedClientsSheet.filterInstalled(official).size());
        assertEquals(0, SupportedClientsSheet.filterInstalled(thirdParty).size());
    }
}
