package com.magiii.televipnext.features.messages;

import com.magiii.televipnext.messages.MessageStorage;
import com.magiii.televipnext.obfuscate.ObfuscationManager;
import com.magiii.televipnext.obfuscate.struct.ClientObfuscationData;
import com.magiii.televipnext.vault.VaultBackupCodec;
import com.magiii.televipnext.vault.VaultDatabase;
import com.magiii.televipnext.vault.VaultMediaStore;
import com.magiii.televipnext.vault.VaultModels;
import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.NotificationCenter;
import com.magiii.televipnext.virtuals.tgnet.NativeByteBuffer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ShowDeletedMessagesTest {

    private static class FakeBaseControllerNamed {
        protected final int currentAccount;

        FakeBaseControllerNamed(int acc) {
            this.currentAccount = acc;
        }
    }

    private static final class FakeMessagesStorageNamed extends FakeBaseControllerNamed {
        FakeMessagesStorageNamed(int acc) {
            super(acc);
        }
    }

    private static class FakeBaseControllerObfuscated {
        protected final int a;
        protected final String tag = "storage";

        FakeBaseControllerObfuscated(int acc) {
            this.a = acc;
        }
    }

    private static final class FakeMessagesStorageObfuscated extends FakeBaseControllerObfuscated {
        FakeMessagesStorageObfuscated(int acc) {
            super(acc);
        }
    }

    private static final class FakeNotificationCenterNamed {
        int currentAccount;

        FakeNotificationCenterNamed(int acc) {
            this.currentAccount = acc;
        }
    }

    private static final class FakeNotificationCenterObfuscated {
        static final FakeNotificationCenterObfuscated[] X5 = new FakeNotificationCenterObfuscated[4];
        int someOtherInt = 99;
    }

    private static final class FakeNativeBufferNamed {
        ByteBuffer buffer;
        long address;
    }

    private static final class FakeNativeBufferObfuscated {
        ByteBuffer f;
        long a;
    }

    private static final class FakeNativeBufferAmbiguous {
        ByteBuffer a;
        ByteBuffer b;
    }

    @Test
    public void shouldKeepChannelFlagsClassifiesBroadcastChannelsVsSupergroups() {
        // 2/3 mode (Groups ON, Channels OFF)
        assertFalse(ShowDeletedMessages.shouldKeepChannelFlags(true, false, true, false));   // Broadcast channel -> drop
        assertTrue(ShowDeletedMessages.shouldKeepChannelFlags(false, true, true, false));    // Supergroup -> keep
        assertTrue(ShowDeletedMessages.shouldKeepChannelFlags(true, true, true, false));     // Hybrid/gigagroup -> keep
        assertTrue(ShowDeletedMessages.shouldKeepChannelFlags(false, false, true, false));   // Basic/other -> keep

        // Channels-only mode (Groups OFF, Channels ON)
        assertTrue(ShowDeletedMessages.shouldKeepChannelFlags(true, false, false, true));    // Broadcast channel -> keep
        assertFalse(ShowDeletedMessages.shouldKeepChannelFlags(false, true, false, true));   // Supergroup -> drop

        // Both ON or both OFF short-circuit uniformly
        assertTrue(ShowDeletedMessages.shouldKeepChannelFlags(true, false, true, true));
        assertTrue(ShowDeletedMessages.shouldKeepChannelFlags(false, true, true, true));
        assertFalse(ShowDeletedMessages.shouldKeepChannelFlags(true, false, false, false));
        assertFalse(ShowDeletedMessages.shouldKeepChannelFlags(false, true, false, false));
    }

    @Test
    public void shouldKeepNonChannelFlagAndUidFilterRespectPrivateVsBasicGroups() {
        // Both off -> never keep
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelFlag(Boolean.TRUE, false, false));
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelFlag(Boolean.FALSE, false, false));
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelFlag(null, false, false));

        // Private ON, Groups OFF
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelFlag(Boolean.TRUE, true, false));
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelFlag(Boolean.FALSE, true, false));
        // Unknown in RAM defers to SQLite uid inspection
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelFlag(null, true, false));

        // Private OFF, Groups ON
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelFlag(Boolean.TRUE, false, true));
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelFlag(Boolean.FALSE, false, true));
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelFlag(null, false, true));

        // SQLite uid classification (uid > 0 = private, uid < 0 = basic group)
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelUid(123456L, true, false));
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelUid(-98765L, true, false));
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelUid(123456L, false, true));
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelUid(-98765L, false, true));
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelUid(123456L, true, true));
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelUid(-98765L, true, true));
        assertFalse(ShowDeletedMessages.shouldKeepNonChannelUid(0L, false, false));
        assertTrue(ShowDeletedMessages.shouldKeepNonChannelUid(0L, true, false));
    }

    @Test
    public void shouldSkipStorageDeleteModeOnlySkipsWelcomeMessagesCleanup() {
        assertTrue(ShowDeletedMessages.shouldSkipStorageDeleteMode(9));
        assertFalse(ShowDeletedMessages.shouldSkipStorageDeleteMode(0));
        assertFalse(ShowDeletedMessages.shouldSkipStorageDeleteMode(1));
        assertFalse(ShowDeletedMessages.shouldSkipStorageDeleteMode(5));
    }

    @Test
    public void extractPositiveIdsFiltersInvalidEntries() {
        List<Object> raw = Arrays.asList(10, 0, -5, "bad", null, 42);
        ArrayList<Integer> out = ShowDeletedMessages.extractPositiveIds(raw);
        assertEquals(Arrays.asList(10, 42), out);
        assertEquals(Collections.emptyList(), ShowDeletedMessages.extractPositiveIds(null));
    }

    @Test
    public void resolvesCurrentAccountFromBaseControllerAndNotificationCenter() {
        assertEquals(2, MessagesStorage.resolveAccountFromController(new FakeMessagesStorageNamed(2)));
        assertEquals(1, MessagesStorage.resolveAccountFromController(new FakeMessagesStorageObfuscated(1)));
        assertEquals(-1, MessagesStorage.resolveAccountFromController(null));

        assertEquals(3, NotificationCenter.resolveAccountFromObject(new FakeNotificationCenterNamed(3)));

        FakeNotificationCenterObfuscated nc0 = new FakeNotificationCenterObfuscated();
        FakeNotificationCenterObfuscated nc2 = new FakeNotificationCenterObfuscated();
        FakeNotificationCenterObfuscated.X5[0] = nc0;
        FakeNotificationCenterObfuscated.X5[2] = nc2;
        assertEquals(0, NotificationCenter.resolveAccountFromObject(nc0));
        assertEquals(2, NotificationCenter.resolveAccountFromObject(nc2));
        assertEquals(-1, NotificationCenter.resolveAccountFromObject(new FakeNotificationCenterObfuscated()));
    }

    @Test
    public void deletedMessagesConfigFormatsComposableBadgePartsColorsAndDeltas() {
        long sampleMs = 1_700_000_000_000L;
        int icon = DeletedMessagesConfig.PART_ICON;
        int text = DeletedMessagesConfig.PART_TEXT;
        int time = DeletedMessagesConfig.PART_TIME;

        // Normalization & non-empty toggle guard
        assertEquals(text, DeletedMessagesConfig.normalizeBadgeParts(0));
        assertEquals(text, DeletedMessagesConfig.togglePartBit(text, text, false)); // cannot turn off last part
        assertEquals(icon | text, DeletedMessagesConfig.togglePartBit(text, icon, true));
        assertEquals(icon, DeletedMessagesConfig.togglePartBit(icon | text, text, false));

        // Icon presence across combinations
        assertFalse(DeletedMessagesConfig.includesIcon(text));
        assertTrue(DeletedMessagesConfig.includesIcon(icon));
        assertTrue(DeletedMessagesConfig.includesIcon(icon | text));
        assertTrue(DeletedMessagesConfig.includesIcon(icon | time));
        assertTrue(DeletedMessagesConfig.includesIcon(icon | text | time));

        // All 7 combinations of text formatting
        assertEquals("deleted", DeletedMessagesConfig.formatBadgeText("deleted", text, sampleMs));
        assertEquals("", DeletedMessagesConfig.formatBadgeText("deleted", icon, sampleMs));
        assertEquals("deleted", DeletedMessagesConfig.formatBadgeText("deleted", icon | text, sampleMs));

        String textTime = DeletedMessagesConfig.formatBadgeText("deleted", text | time, sampleMs);
        assertTrue(textTime.startsWith("deleted \u00B7 ") && textTime.length() >= "deleted \u00B7 00:00".length());
        assertEquals(textTime, DeletedMessagesConfig.formatBadgeText("deleted", icon | text | time, sampleMs));
        assertEquals("deleted", DeletedMessagesConfig.formatBadgeText("deleted", text | time, 0L));

        String timeOnly = DeletedMessagesConfig.formatBadgeText("deleted", time, sampleMs);
        assertEquals(5, timeOnly.length()); // HH:mm
        assertEquals(':', timeOnly.charAt(2));
        assertEquals(timeOnly, DeletedMessagesConfig.formatBadgeText("deleted", icon | time, sampleMs));
        assertEquals("", DeletedMessagesConfig.formatBadgeText("deleted", icon | time, 0L));
        assertEquals("deleted", DeletedMessagesConfig.formatBadgeText("deleted", time, 0L)); // fallback when no timestamp
        assertEquals("deleted", DeletedMessagesConfig.formatBadgeText("", 0, 0L));

        assertEquals(DeletedMessagesConfig.COLOR_PRESETS[0], DeletedMessagesConfig.resolveBadgeColor(-1));
        assertEquals(DeletedMessagesConfig.COLOR_PRESETS[0], DeletedMessagesConfig.resolveBadgeColor(99));
        assertEquals(DeletedMessagesConfig.COLOR_PRESETS[3], DeletedMessagesConfig.resolveBadgeColor(DeletedMessagesConfig.COLOR_BLUE));

        assertEquals("", DeletedMessagesConfig.formatDeletionDelta(0L, sampleMs));
        assertEquals("0s", DeletedMessagesConfig.formatDeletionDelta(1000L, 900_000L));
        assertEquals("45s", DeletedMessagesConfig.formatDeletionDelta(1000L, 1_045_000L));
        assertEquals("2m 5s", DeletedMessagesConfig.formatDeletionDelta(1000L, 1_125_000L));
        assertEquals("3h 10m", DeletedMessagesConfig.formatDeletionDelta(1000L, 1_000_000L + (3 * 3600 + 10 * 60) * 1000L));
        assertEquals("2d 4h", DeletedMessagesConfig.formatDeletionDelta(1000L, 1_000_000L + (52 * 3600) * 1000L));
    }

    @Test
    public void deletedMessagesConfigTtlAndExcludedDialogsCodecWorkCleanly() {
        assertEquals(0, DeletedMessagesConfig.normalizeTtlDays(-5));
        assertEquals(0, DeletedMessagesConfig.normalizeTtlDays(0));
        assertEquals(7, DeletedMessagesConfig.normalizeTtlDays(7));
        assertEquals(30, DeletedMessagesConfig.normalizeTtlDays(30));

        Map<Long, String> input = new LinkedHashMap<>();
        input.put(-100123456L, "Tech\tGroup\nNews");
        input.put(555777L, "Alice");
        String encoded = DeletedMessagesConfig.encodeExcludedDialogs(input);
        Map<Long, String> parsed = DeletedMessagesConfig.parseExcludedDialogs(encoded + "\n\nbadline\n0\tZero");

        assertEquals(2, parsed.size());
        assertEquals("Tech Group News", parsed.get(-100123456L));
        assertEquals("Alice", parsed.get(555777L));
        assertTrue(DeletedMessagesConfig.isDialogExcluded(parsed, -100123456L));
        assertTrue(DeletedMessagesConfig.isDialogExcluded(parsed, 555777L));
        assertFalse(DeletedMessagesConfig.isDialogExcluded(parsed, 999L));
        assertFalse(DeletedMessagesConfig.isDialogExcluded(parsed, 0L));
    }

    @Test
    public void vaultJsonRoundtripAndTimestampCacheWork() {
        byte[] rawBlob = new byte[]{0x01, 0x02, 0x03, 0x04, 0x00, 0x00, 0x00, (byte) 0x80, 0x7F};
        VaultModels.DeletedEntry e1 = new VaultModels.DeletedEntry(
                0,
                -100999888L,
                42,
                777111L,
                "Nguyễn \"Văn\" A",
                "Nhóm Dev\nTeleVip",
                "Xin chào! Line 2 with \\slash and \"quotes\" \uD83D\uDE80",
                "[Photo]",
                1_700_000_100L,
                1_700_000_250_000L,
                true,
                rawBlob);
        VaultModels.DeletedEntry e2 = new VaultModels.DeletedEntry(
                0,
                12345L,
                99,
                12345L,
                "Bob",
                "Bob",
                "Plain message",
                "",
                1_700_000_300L,
                1_700_000_400_000L,
                false,
                null);

        String json = VaultBackupCodec.serializeToJson(Arrays.asList(e1, e2), Collections.emptyList(), false);
        VaultBackupCodec.ImportBundle parsedBundle = VaultBackupCodec.parseFromJson(json, 1, null);
        assertTrue(parsedBundle.validFormat);
        List<VaultModels.DeletedEntry> parsed = parsedBundle.deletedEntries;
        assertEquals(2, parsed.size());

        VaultModels.DeletedEntry p1 = parsed.get(0);
        assertEquals(1, p1.account);
        assertEquals(-100999888L, p1.dialogId);
        assertEquals(42, p1.msgId);
        assertEquals(777111L, p1.senderId);
        assertEquals("Nguyễn \"Văn\" A", p1.senderName);
        assertEquals("Nhóm Dev\nTeleVip", p1.dialogTitle);
        assertEquals("Xin chào! Line 2 with \\slash and \"quotes\" \uD83D\uDE80", p1.messageText);
        assertEquals("[Photo]", p1.mediaSummary);
        assertEquals(1_700_000_100L, p1.sentAtSec);
        assertEquals(1_700_000_250_000L, p1.deletedAtMs);
        assertTrue(p1.isChannel);
        assertArrayEquals(rawBlob, p1.rawData);

        VaultModels.DeletedEntry p2 = parsed.get(1);
        assertEquals(12345L, p2.dialogId);
        assertEquals(99, p2.msgId);
        assertFalse(p2.isChannel);
        assertNull(p2.rawData);

        assertFalse(VaultBackupCodec.parseFromJson("", 0, null).validFormat);
        assertFalse(VaultBackupCodec.parseFromJson("{invalid", 0, null).validFormat);

        // Lock-free timestamp cache (non-channel fallback + zero cross-channel collision)
        VaultDatabase.putTimestampCache(2, 555L, 777, 1_712_345_678_000L, false);
        assertEquals(1_712_345_678_000L, VaultDatabase.getCachedDeletedAtMs(2, 555L, 777, false));
        assertEquals(1_712_345_678_000L, VaultDatabase.getCachedDeletedAtMs(2, 0L, 777, false));
        assertEquals(0L, VaultDatabase.getCachedDeletedAtMs(2, 555L, 888, false));

        // Channel message IDs are per-channel and must never bleed across channels
        VaultDatabase.putTimestampCache(2, -100111L, 12, 1_712_999_000_000L, true);
        assertEquals(1_712_999_000_000L, VaultDatabase.getCachedDeletedAtMs(2, -100111L, 12, true));
        assertEquals(0L, VaultDatabase.getCachedDeletedAtMs(2, -100222L, 12, true));
        assertEquals(0L, VaultDatabase.getCachedDeletedAtMs(2, 0L, 12, false));

        // Safe bounded UTF-8 file stream reader
        try {
            byte[] utf8 = json.getBytes(StandardCharsets.UTF_8);
            assertEquals(json, VaultBackupCodec.readUtf8StreamBounded(new ByteArrayInputStream(utf8), utf8.length + 16));
            assertNull(VaultBackupCodec.readUtf8StreamBounded(new ByteArrayInputStream(utf8), 8));
            assertNull(VaultBackupCodec.readUtf8StreamBounded(null, 1024));
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    @Test
    public void nativeByteBufferResolvesNamedAndObfuscatedByteBufferField() {
        Field named = NativeByteBuffer.findByteBufferField(FakeNativeBufferNamed.class);
        assertNotNull(named);
        assertEquals("buffer", named.getName());

        Field obf = NativeByteBuffer.findByteBufferField(FakeNativeBufferObfuscated.class);
        assertNotNull(obf);
        assertEquals("f", obf.getName());

        assertNull(NativeByteBuffer.findByteBufferField(FakeNativeBufferAmbiguous.class));
        assertNull(NativeByteBuffer.findByteBufferField(null));
    }

    // Mock R8-obfuscated TL classes mirroring Nekogram/Momogram (short renamed classes & fields)
    private static class ObfMsg {
        Object i; // media
    }
    private static class ObfMedia {
        Object e; // photo
        Object f; // geo
        Object C; // webpage
        String x; // phone_number
        Object L; // storyItem
        Object r; // document
        boolean S; // video
        boolean T; // round
        boolean U; // voice
    }
    private static final class ObfEmptyMedia extends ObfMedia {}
    private static final class ObfPollMedia extends ObfMedia {}
    private static final class ObfDiceMedia extends ObfMedia {}
    private static final class ObfDoc {
        String h; // mime_type
        List<Object> o; // attributes
    }

    @Test
    public void describeMessageMediaSupportsR8ObfuscatedClassesAndFields() throws Exception {
        String json = "{"
                + "\"classes\":["
                + "{\"o\":\"org.telegram.tgnet.TLRPC$TL_messageMediaEmpty\",\"r\":\"" + ObfEmptyMedia.class.getName() + "\"},"
                + "{\"o\":\"org.telegram.tgnet.TLRPC$TL_messageMediaPoll\",\"r\":\"" + ObfPollMedia.class.getName() + "\"},"
                + "{\"o\":\"org.telegram.tgnet.TLRPC$TL_messageMediaDice\",\"r\":\"" + ObfDiceMedia.class.getName() + "\"}"
                + "],"
                + "\"fields\":["
                + "{\"c\":\"TLRPC$Message\",\"o\":\"media\",\"r\":\"i\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"photo\",\"r\":\"e\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"geo\",\"r\":\"f\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"webpage\",\"r\":\"C\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"phone_number\",\"r\":\"x\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"storyItem\",\"r\":\"L\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"document\",\"r\":\"r\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"video\",\"r\":\"S\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"round\",\"r\":\"T\"},"
                + "{\"c\":\"TLRPC$MessageMedia\",\"o\":\"voice\",\"r\":\"U\"},"
                + "{\"c\":\"TLRPC$Document\",\"o\":\"mime_type\",\"r\":\"h\"},"
                + "{\"c\":\"TLRPC$Document\",\"o\":\"attributes\",\"r\":\"o\"}"
                + "],"
                + "\"methods\":[]"
                + "}";

        Field curField = ObfuscationManager.class.getDeclaredField("currentClientData");
        curField.setAccessible(true);
        Object prev = curField.get(null);
        try {
            curField.set(null, ClientObfuscationData.parse(json, "{}"));

            ObfMsg msg = new ObfMsg();
            msg.i = new ObfEmptyMedia();
            assertEquals("", MessageStorage.describeMessageMedia(msg));

            msg.i = new ObfPollMedia();
            assertEquals("[Poll]", MessageStorage.describeMessageMedia(msg));

            msg.i = new ObfDiceMedia();
            assertEquals("[Dice]", MessageStorage.describeMessageMedia(msg));

            ObfMedia photo = new ObfMedia();
            photo.e = new Object();
            msg.i = photo;
            assertEquals("[Photo]", MessageStorage.describeMessageMedia(msg));

            ObfMedia geo = new ObfMedia();
            geo.f = new Object();
            msg.i = geo;
            assertEquals("[Location]", MessageStorage.describeMessageMedia(msg));

            ObfMedia contact = new ObfMedia();
            contact.x = "+15550001234";
            msg.i = contact;
            assertEquals("[Contact]", MessageStorage.describeMessageMedia(msg));

            ObfMedia link = new ObfMedia();
            link.C = new Object();
            msg.i = link;
            assertEquals("[Link]", MessageStorage.describeMessageMedia(msg));

            ObfMedia story = new ObfMedia();
            story.L = new Object();
            msg.i = story;
            assertEquals("[Story]", MessageStorage.describeMessageMedia(msg));

            ObfMedia voice = new ObfMedia();
            voice.r = new ObfDoc();
            voice.U = true;
            msg.i = voice;
            assertEquals("[Voice]", MessageStorage.describeMessageMedia(msg));

            ObfMedia round = new ObfMedia();
            round.r = new ObfDoc();
            round.T = true;
            msg.i = round;
            assertEquals("[Video Note]", MessageStorage.describeMessageMedia(msg));

            ObfDoc stickerDoc = new ObfDoc();
            stickerDoc.h = "application/x-tgsticker";
            ObfMedia sticker = new ObfMedia();
            sticker.r = stickerDoc;
            msg.i = sticker;
            assertEquals("[Sticker]", MessageStorage.describeMessageMedia(msg));

            ObfDoc gifDoc = new ObfDoc();
            gifDoc.h = "image/gif";
            ObfMedia gif = new ObfMedia();
            gif.r = gifDoc;
            msg.i = gif;
            assertEquals("[GIF]", MessageStorage.describeMessageMedia(msg));
        } finally {
            curField.set(null, prev);
        }
    }

    @Test
    public void outgoingFlagsAndDialogWipeModesClassifyAccurately() {
        // TLRPC$Message out flag is bit 1 (value 2)
        assertTrue(ShowDeletedMessages.isOutgoingFlags(2));
        assertTrue(ShowDeletedMessages.isOutgoingFlags(2 | ShowDeletedMessages.FLAG_DELETED));
        assertFalse(ShowDeletedMessages.isOutgoingFlags(0));
        assertFalse(ShowDeletedMessages.isOutgoingFlags(1));
        assertFalse(ShowDeletedMessages.isOutgoingFlags(ShowDeletedMessages.FLAG_DELETED));

        // MessagesController#deleteDialog7 isOnlyHistory modes:
        // 0 = local delete chat, 1 = local clear history, 2 = remote server wipe
        assertTrue(ShowDeletedMessages.isLocalDialogWipeMode(0));
        assertTrue(ShowDeletedMessages.isLocalDialogWipeMode(1));
        assertFalse(ShowDeletedMessages.isLocalDialogWipeMode(2));

        assertTrue(ShowDeletedMessages.isRemoteDialogWipeMode(2));
        assertFalse(ShowDeletedMessages.isRemoteDialogWipeMode(0));
        assertFalse(ShowDeletedMessages.isRemoteDialogWipeMode(1));
    }

    @Test
    public void deletedMessagesConfigSnapshotPreservesNewBehaviorToggles() {
        DeletedMessagesConfig.Snapshot snap = new DeletedMessagesConfig.Snapshot(
                true,
                true,
                true,
                true,
                true,
                DeletedMessagesConfig.DEFAULT_BADGE_PARTS,
                DeletedMessagesConfig.COLOR_RED,
                30,
                Collections.singletonMap(-100555L, "Muted Chat"));
        assertTrue(snap.archiveEnabled);
        assertTrue(snap.ignoreBots);
        assertTrue(snap.ignoreOwnMessages);
        assertTrue(snap.saveMediaFiles);
        assertTrue(snap.highlightBubble);
        assertEquals(DeletedMessagesConfig.DEFAULT_BADGE_PARTS, snap.badgeParts);
        assertEquals(DeletedMessagesConfig.COLOR_RED, snap.colorPreset);
        assertEquals(30, snap.ttlDays);
        assertTrue(snap.isDialogExcluded(-100555L));
        assertFalse(snap.isDialogExcluded(123L));
    }

    @Test
    public void vaultMediaStoreEnforcesCapsSanitizesExtensionsAndDetectsTypes() throws Exception {
        // Extension sanitization & type classification
        assertEquals(".jpg", VaultMediaStore.extractSafeExtension("photo_123.JPG"));
        assertEquals(".ogg", VaultMediaStore.extractSafeExtension("/cache/voice.ogg"));
        assertEquals("", VaultMediaStore.extractSafeExtension("no_ext"));
        assertEquals("", VaultMediaStore.extractSafeExtension("evil.exe/../../x"));
        assertEquals("", VaultMediaStore.extractSafeExtension("too.verylongextension"));

        assertTrue(VaultMediaStore.isImageFile("/a/b/pic.jpeg"));
        assertTrue(VaultMediaStore.isImageFile("/a/b/pic.webp"));
        assertFalse(VaultMediaStore.isImageFile("/a/b/voice.ogg"));

        assertTrue(VaultMediaStore.isAudioFile("/a/b/voice.ogg"));
        assertTrue(VaultMediaStore.isAudioFile("/a/b/song.mp3"));
        assertFalse(VaultMediaStore.isAudioFile("/a/b/pic.jpg"));

        assertEquals("image/jpeg", VaultMediaStore.guessMimeType("a.jpg"));
        assertEquals("audio/ogg", VaultMediaStore.guessMimeType("voice.ogg"));
        assertEquals("video/mp4", VaultMediaStore.guessMimeType("clip.mp4"));
        assertEquals("application/pdf", VaultMediaStore.guessMimeType("doc.pdf"));
        assertEquals("application/octet-stream", VaultMediaStore.guessMimeType("bin.unknown"));

        // Bounded copy + dedup + per-file cap + total vault cap
        File tmpRoot = Files.createTempDirectory("televip_media_vault_test").toFile();
        File vaultDir = new File(tmpRoot, "media");
        try {
            File srcSmall = new File(tmpRoot, "photo.jpg");
            byte[] payload1 = new byte[120];
            Arrays.fill(payload1, (byte) 0x5A);
            try (FileOutputStream fos = new FileOutputStream(srcSmall)) {
                fos.write(payload1);
            }

            // Copy succeeds within limits
            String saved1 = VaultMediaStore.backupFileToDir(vaultDir, 0, -1001L, 10, srcSmall, 200L, 300L);
            assertFalse(saved1.isEmpty());
            File savedFile1 = new File(saved1);
            assertTrue(savedFile1.isFile());
            assertEquals(120L, savedFile1.length());
            assertEquals("acc0_-1001_10.jpg", savedFile1.getName());

            // Deduplication reuses identical existing file
            String savedDup = VaultMediaStore.backupFileToDir(vaultDir, 0, -1001L, 10, srcSmall, 200L, 300L);
            assertEquals(saved1, savedDup);

            // Second file fits inside 300B total cap (120 + 120 = 240 <= 300)
            String saved2 = VaultMediaStore.backupFileToDir(vaultDir, 0, -1001L, 11, srcSmall, 200L, 300L);
            assertFalse(saved2.isEmpty());

            // Third file exceeds 300B total cap (240 + 120 = 360 > 300) -> rejected cleanly
            String rejectedTotal = VaultMediaStore.backupFileToDir(vaultDir, 0, -1001L, 12, srcSmall, 200L, 300L);
            assertEquals("", rejectedTotal);

            // File exceeding per-file cap (250 > 200) -> rejected cleanly
            File srcTooBig = new File(tmpRoot, "big.mp4");
            try (FileOutputStream fos = new FileOutputStream(srcTooBig)) {
                fos.write(new byte[250]);
            }
            String rejectedPerFile = VaultMediaStore.backupFileToDir(vaultDir, 0, -1001L, 13, srcTooBig, 200L, 1000L);
            assertEquals("", rejectedPerFile);
        } finally {
            File[] children = vaultDir.listFiles();
            if (children != null) {
                for (File f : children) //noinspection ResultOfMethodCallIgnored
                    f.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            vaultDir.delete();
            File[] rootChildren = tmpRoot.listFiles();
            if (rootChildren != null) {
                for (File f : rootChildren) //noinspection ResultOfMethodCallIgnored
                    f.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tmpRoot.delete();
        }
    }
}
