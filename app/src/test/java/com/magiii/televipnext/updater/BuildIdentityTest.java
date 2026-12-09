package com.magiii.televipnext.updater;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BuildIdentityTest {

    @Test
    public void releaseBuildFormatsCleanVersionWithoutDevSuffix() {
        assertEquals("", BuildIdentity.formatDevBadgeLabel(false, "4dcb8aa", false));
        assertEquals("v1.5.1", BuildIdentity.formatDisplayVersionTag("1.5.1", false, "4dcb8aa", false));
        assertEquals("v1.5.1 (21)", BuildIdentity.formatDiagnosticVersion("1.5.1", 21L, false, "4dcb8aa", 0, false));
    }

    @Test
    public void devBuildFormatsCommitDirtyAndAheadClearly() {
        assertEquals("DEV \u00b7 4dcb8aa", BuildIdentity.formatDevBadgeLabel(true, "4dcb8aa", false));
        assertEquals("DEV \u00b7 4dcb8aa*", BuildIdentity.formatDevBadgeLabel(true, "4dcb8aa", true));
        assertEquals("DEV", BuildIdentity.formatDevBadgeLabel(true, "", false));
        assertEquals("DEV*", BuildIdentity.formatDevBadgeLabel(true, "", true));

        assertEquals("v1.5.1-dev (4dcb8aa)", BuildIdentity.formatDisplayVersionTag("1.5.1", true, "4dcb8aa", false));
        assertEquals("v1.5.1-dev (4dcb8aa*)", BuildIdentity.formatDisplayVersionTag("1.5.1", true, "4dcb8aa", true));
        assertEquals("v1.5.1-dev", BuildIdentity.formatDisplayVersionTag("1.5.1", true, "", false));

        assertEquals("v1.5.1-dev (21 \u00b7 +9 \u00b7 4dcb8aa)",
                BuildIdentity.formatDiagnosticVersion("1.5.1", 21L, true, "4dcb8aa", 9, false));
        assertEquals("v1.5.1-dev (21 \u00b7 +9 \u00b7 4dcb8aa*)",
                BuildIdentity.formatDiagnosticVersion("1.5.1", 21L, true, "4dcb8aa", 9, true));
        assertEquals("v1.5.1-dev (21 \u00b7 4dcb8aa)",
                BuildIdentity.formatDiagnosticVersion("1.5.1", 21L, true, "4dcb8aa", 0, false));
    }
}
