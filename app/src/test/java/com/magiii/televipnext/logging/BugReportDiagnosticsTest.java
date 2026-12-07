package com.magiii.televipnext.logging;

import com.magiii.televipnext.xposed.XposedCompat;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BugReportDiagnosticsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void sanitizeRedactsTokensApiKeysBearerAndPhones() {
        String raw = "token=123456789:ABCDEFGHIJKLMNOPQRSTUVWXYZ12345 "
                + "key=sk-proj1234567890abcdef auth=Bearer eyJhbGciOiJIUzI1NiJ9.payload "
                + "deepl=DeepL-Auth-Key 12345678-aaaa-bbbb-cccc-1234567890ab:fx "
                + "url=https://api.example.com/t?api_key=mySecret123&x=1 "
                + "phone=+84912345678 fmt=+84 912 345 678 us=+1 (555) 123-4567 normal=12345";
        String clean = DiagnosticLogBuffer.sanitize(raw);

        assertFalse(clean.contains("123456789:ABCDEF"));
        assertFalse(clean.contains("sk-proj1234567890abcdef"));
        assertFalse(clean.contains("eyJhbGciOiJIUzI1NiJ9"));
        assertFalse(clean.contains("12345678-aaaa-bbbb"));
        assertFalse(clean.contains("mySecret123"));
        assertFalse(clean.contains("+84912345678"));
        assertFalse(clean.contains("+84 912 345 678"));
        assertFalse(clean.contains("+1 (555) 123-4567"));
        assertTrue(clean.contains("[REDACTED_TOKEN]"));
        assertTrue(clean.contains("[REDACTED_KEY]"));
        assertTrue(clean.contains("Bearer [REDACTED]"));
        assertTrue(clean.contains("DeepL-Auth-Key [REDACTED]"));
        assertTrue(clean.contains("api_key=[REDACTED]&x=1"));
        assertTrue(clean.contains("[REDACTED_PHONE]"));
        assertTrue(clean.contains("normal=12345"));
    }

    @Test
    public void flushNowOnUnloadedBufferDoesNotWipePersistedLogs() throws Exception {
        File logFile = new File(tmp.newFolder(), "recent_errors.log");
        DiagnosticLogBuffer writer = new DiagnosticLogBuffer(logFile, false);
        writer.recordAt(1700000000000L, "E", "Persisted crash before restart", null);
        assertTrue(logFile.isFile());

        // Cold buffer calls flushNow() before ever calling getEntries()/record()
        DiagnosticLogBuffer cold = new DiagnosticLogBuffer(logFile, false);
        cold.flushNow();
        assertTrue(logFile.isFile());
        assertEquals(1, cold.getEntryCount());
        assertTrue(cold.getEntries().get(0).contains("Persisted crash before restart"));
    }

    @Test
    public void ringBufferPersistsReloadsEvictsBreadcrumbsAndClears() throws Exception {
        File logFile = new File(tmp.newFolder(), "recent_errors.log");
        DiagnosticLogBuffer buf = new DiagnosticLogBuffer(logFile, false);

        buf.recordBreadcrumb("Startup", "Completed in 42ms (6/6 steps OK)");
        assertEquals(1, buf.getBreadcrumbs().size());
        assertTrue(buf.getBreadcrumbs().get(0).contains("Startup: Completed in 42ms"));

        buf.recordAt(1700000000000L, "W", "Hook fallback warning", null);
        buf.recordAt(1700000005000L, "E", "Resolver error", new IllegalStateException("boom"));

        assertEquals(2, buf.getEntryCount());
        assertTrue(logFile.isFile());

        // Reload into a fresh buffer instance to verify persistence across restarts
        DiagnosticLogBuffer reloaded = new DiagnosticLogBuffer(logFile, false);
        List<String> loaded = reloaded.getEntries();
        assertEquals(2, loaded.size());
        assertTrue(loaded.get(0).contains("[W] Hook fallback warning"));
        assertTrue(loaded.get(1).contains("[E] Resolver error"));
        assertTrue(loaded.get(1).contains("IllegalStateException: boom"));

        // Eviction cap
        for (int i = 0; i < DiagnosticLogBuffer.MAX_ENTRIES + 15; i++) {
            reloaded.recordAt(1700000010000L + i * 1000L, "E", "err-" + i, null);
        }
        assertEquals(DiagnosticLogBuffer.MAX_ENTRIES, reloaded.getEntryCount());
        List<String> afterEvict = reloaded.getEntries();
        assertTrue(afterEvict.get(afterEvict.size() - 1)
                .contains("err-" + (DiagnosticLogBuffer.MAX_ENTRIES + 14)));

        // Clear deletes file and empties buffer
        reloaded.clear();
        assertEquals(0, reloaded.getEntryCount());
        assertFalse(logFile.exists());
    }

    @Test
    public void consecutiveDuplicateErrorsCollapseAndContinueAcrossRestart() throws Exception {
        File logFile = new File(tmp.newFolder(), "recent_errors.log");
        DiagnosticLogBuffer buf = new DiagnosticLogBuffer(logFile, false);

        buf.recordAt(1700000000000L, "W", "Root warning before burst", null);
        for (int i = 0; i < 50; i++) {
            buf.recordAt(1700000010000L + i * 1000L, "E", "Repeated draw error", null);
        }

        // All 50 identical errors occupy only 1 slot; the earlier warning is never evicted
        assertEquals(2, buf.getEntryCount());
        List<String> entries = buf.getEntries();
        assertTrue(entries.get(0).contains("Root warning before burst"));
        assertTrue(entries.get(1).contains("Repeated draw error"));
        assertTrue(entries.get(1).contains("(\u00D750, last "));

        // Reload from disk and record 1 more identical error -> continues incrementing to 51
        DiagnosticLogBuffer reloaded = new DiagnosticLogBuffer(logFile, false);
        assertEquals(2, reloaded.getEntryCount());
        reloaded.recordAt(1700000099000L, "E", "Repeated draw error", null);
        assertEquals(2, reloaded.getEntryCount());
        assertTrue(reloaded.getEntries().get(1).contains("(\u00D751, last "));

        // A different error creates a new slot cleanly
        reloaded.recordAt(1700000105000L, "E", "Different error", null);
        assertEquals(3, reloaded.getEntryCount());
    }

    @Test(timeout = 3000L)
    public void defaultBufferHandlesEarlyLogWithoutReentrancyHang() {
        DiagnosticLogBuffer.getDefault().clear();
        DiagnosticLogBuffer.recordDefault("W", "early classload warning", null);
        assertEquals(1, DiagnosticLogBuffer.getDefault().getEntryCount());
        assertTrue(DiagnosticLogBuffer.getDefault().getEntries().get(0).contains("early classload warning"));
        DiagnosticLogBuffer.getDefault().clear();
    }

    @Test
    public void buildTelegramBotUrlNormalizesHandles() {
        assertEquals("televipnext_bot", DiagnosticReportBuilder.normalizeBotHandle("@televipnext_bot"));
        assertEquals("televipnext_bot", DiagnosticReportBuilder.normalizeBotHandle("https://t.me/televipnext_bot?start=1"));
        assertEquals("televipnext_bot", DiagnosticReportBuilder.normalizeBotHandle(""));
        assertEquals("@televipnext_bot", DiagnosticReportBuilder.formatDisplayHandle("televipnext_bot"));
        assertEquals("https://t.me/televipnext_bot",
                DiagnosticReportBuilder.buildTelegramBotUrl("@televipnext_bot"));
    }

    @Test
    public void frameworkDetectionIdentifiesModernAndLegacyFrameworks() {
        assertEquals(
                "Vector v1.2.0 (120) · API 102",
                XposedCompat.formatModernFrameworkSummary("Vector", "1.2.0", 120L, 102, "org.matrix.vector.XposedImpl"));
        assertEquals(
                "LSPosed v1.10.2 (7182) · API 101",
                XposedCompat.formatModernFrameworkSummary("LSPosed", "v1.10.2", 7182L, 101, ""));
        assertEquals(
                "Vector · API 102",
                XposedCompat.formatModernFrameworkSummary("", "", 0L, 102, "org.matrix.vector.bridge.VectorModule"));
        assertEquals(
                "Modern Xposed · API 101",
                XposedCompat.formatModernFrameworkSummary("", "", 0L, 101, "com.example.UnknownImpl"));

        assertEquals(
                "LSPosed (Legacy API 93)",
                XposedCompat.formatLegacyFrameworkSummary("LSPosed-Bridge", "", false, 93));
        assertEquals(
                "LSPatch (Legacy API 93)",
                XposedCompat.formatLegacyFrameworkSummary("LSPosed-Bridge", "", true, 93));
        assertEquals(
                "Vector (Legacy API 93)",
                XposedCompat.formatLegacyFrameworkSummary("Vector-Bridge", "", false, 93));
        assertEquals(
                "EdXposed (Legacy API 93)",
                XposedCompat.formatLegacyFrameworkSummary("EdXposed-Bridge", "", false, 93));
        assertEquals(
                "TaiChi (Legacy API 89)",
                XposedCompat.formatLegacyFrameworkSummary("Xposed", "me.weishu.exposed.Loader", false, 89));
        assertEquals(
                "Xposed (Legacy)",
                XposedCompat.formatLegacyFrameworkSummary("Xposed", "", false, 0));
    }

    @Test
    public void versionComparisonAndFormattersWorkAccurately() {
        assertTrue(DiagnosticReportBuilder.compareVersions("13.4.5", "13.4.4") > 0);
        assertTrue(DiagnosticReportBuilder.compareVersions("13.4.4", "13.4.4") == 0);
        assertTrue(DiagnosticReportBuilder.compareVersions("13.2.2", "13.4.1") < 0);
        assertTrue(DiagnosticReportBuilder.compareVersions("13.4.3.0.2", "13.4.3.0.1") > 0);

        assertEquals("Tested <= v13.4.4 (OK)", DiagnosticReportBuilder.formatClientCompat("13.4.4", "13.4.4"));
        assertEquals("NEWER than tested v13.4.4", DiagnosticReportBuilder.formatClientCompat("13.5.0", "13.4.4"));

        assertEquals("512 B", DiagnosticReportBuilder.formatBytes(512L));
        assertEquals("2.0 KB", DiagnosticReportBuilder.formatBytes(2048L));
        assertEquals("1.5 MB", DiagnosticReportBuilder.formatBytes(1572864L));

        assertEquals("<1s", DiagnosticReportBuilder.formatDuration(400L));
        assertEquals("45s", DiagnosticReportBuilder.formatDuration(45000L));
        assertEquals("2m 5s", DiagnosticReportBuilder.formatDuration(125000L));
        assertEquals("1h 1m", DiagnosticReportBuilder.formatDuration(3660000L));
    }

    @Test
    public void fullReportAndCaptionIncludeFrameworkAndRespectPrivacyToggles() {
        DiagnosticReportBuilder.EnvironmentSnapshot snap = new DiagnosticReportBuilder.EnvironmentSnapshot(
                "v1.4.2 (142)",
                "Vector v1.2.0 (120) · API 102",
                "3m 20s",
                "Nekogram",
                "tw.nekomimi.nekogram",
                "v13.4.1 (64001)",
                "Tested <= v13.4.1 (OK)",
                "AutoMapping (C:34, M:92, F:78, TL:12)",
                "Android 15 (API 35)",
                "arm64-v8a",
                "Heap 42/256 MB",
                "412x915 dp @2.63x",
                "LiquidGlass · Dark · Lang: vi",
                "vi",
                false,
                "DeletedDB 128.0 KB · MediaVault 2.4 MB",
                Arrays.asList("ShowDeletedMessages (P+G,Vault)", "SaveEditsHistory"),
                Collections.singletonList("HideStoriesChatList"),
                Collections.singletonList("[06:10:00] Startup: Completed in 38ms (6/6 steps OK)"),
                Collections.singletonList("[2026-12-07 05:30:00] [E] NullPointerException: test")
        );

        assertEquals("Android 15 (API 35) · arm64-v8a", snap.formatSystemSummary());

        String fullWithLogs = DiagnosticReportBuilder.buildFullReport(snap, true, true);
        assertTrue(fullWithLogs.contains("Framework : Vector v1.2.0 (120) · API 102"));
        assertTrue(fullWithLogs.contains("System    : Android 15 (API 35) · arm64-v8a"));
        assertFalse(fullWithLogs.contains("Device"));
        assertTrue(fullWithLogs.contains("AutoMapping (C:34, M:92, F:78, TL:12)"));
        assertTrue(fullWithLogs.contains("[Session Breadcrumbs (1)]"));
        assertTrue(fullWithLogs.contains("[Active Features (2)]"));
        assertTrue(fullWithLogs.contains("[Native Built-in Features (1)]"));
        assertTrue(fullWithLogs.contains("[Recent Warnings, Errors & Crashes (1)]"));
        assertTrue(fullWithLogs.contains("NullPointerException: test"));

        String fullNoLogs = DiagnosticReportBuilder.buildFullReport(snap, false, false);
        assertFalse(fullNoLogs.contains("[Active Features"));
        assertFalse(fullNoLogs.contains("[Native Built-in Features"));
        assertFalse(fullNoLogs.contains("[Recent Warnings, Errors & Crashes"));

        String caption = DiagnosticReportBuilder.buildAttachmentCaption(snap, true, true);
        assertTrue(caption.contains("TeleVip Next — Bug Report"));
        assertTrue(caption.contains("• Module: v1.4.2 (142)"));
        assertTrue(caption.contains("• Framework: Vector v1.2.0 (120) · API 102"));
        assertTrue(caption.contains("• Client: Nekogram v13.4.1"));
        assertTrue(caption.contains("• Features: 2 active"));
        assertTrue(caption.contains("• Logs: 1 recorded"));

        String strippedCaption = DiagnosticReportBuilder.buildAttachmentCaption(snap, false, false);
        assertFalse(strippedCaption.contains("• Features:"));
        assertFalse(strippedCaption.contains("• Logs:"));
    }

    @Test
    public void writeTempReportFileCreatesTxtFileAndPrunesOldReports() throws Exception {
        File dir = tmp.newFolder();
        for (int i = 0; i < 6; i++) {
            File old = new File(dir, "TeleVip_BugReport_2026010" + (i + 1) + "_000000.txt");
            assertTrue(old.createNewFile());
            assertTrue(old.setLastModified(1700000000000L + i * 10_000L));
        }

        File latest = DiagnosticReportBuilder.writeTempReportFileToDir(dir, "=== Full Report ===");
        assertTrue(latest != null && latest.isFile());
        assertTrue(latest.getName().endsWith(".txt"));

        File[] remaining = dir.listFiles((d, name) -> name.startsWith("TeleVip_BugReport_") && name.endsWith(".txt"));
        assertTrue(remaining != null && remaining.length == 5);
    }
}
