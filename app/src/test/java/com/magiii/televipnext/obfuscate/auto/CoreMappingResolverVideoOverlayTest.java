package com.magiii.televipnext.obfuscate.auto;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class CoreMappingResolverVideoOverlayTest {

    @Test
    public void extractsVideoInfoLayoutFromOnLayoutSandwichRegardlessOfExtraPrefixFields() {
        assertEquals("q2", CoreMappingResolver.extractVideoInfoLayoutFromOnLayoutWrites(
                Arrays.asList("P9", "P9", "ta", "ta", "wa", "wa", "na", "q2", "q2", "na")));

        // Fork with extra counter layouts before unlockLayout/videoInfoLayout (e.g. iMe / NagramX / Plus)
        assertEquals("N2", CoreMappingResolver.extractVideoInfoLayoutFromOnLayoutWrites(
                Arrays.asList("ia", "ia", "Ia", "Ia", "Oa", "Oa", "La", "La", "Da", "N2", "N2", "Da")));

        assertNull(CoreMappingResolver.extractVideoInfoLayoutFromOnLayoutWrites(
                Arrays.asList("a", "a", "b", "b")));
        assertNull(CoreMappingResolver.extractVideoInfoLayoutFromOnLayoutWrites(Collections.emptyList()));
        assertNull(CoreMappingResolver.extractVideoInfoLayoutFromOnLayoutWrites(null));
    }
}
