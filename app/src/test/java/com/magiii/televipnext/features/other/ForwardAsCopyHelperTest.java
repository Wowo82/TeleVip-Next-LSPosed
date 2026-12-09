package com.magiii.televipnext.features.other;

import android.net.Uri;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ForwardAsCopyHelperTest {

    @Rule
    public TemporaryFolder tmpFolder = new TemporaryFolder();

    private static final class FakeMessageObject {}

    private static final class FakeAccountInstance {}

    private static final class DummySendMessageParams {
        long monoForumPeer;
    }

    private static final class DummyParamsWithoutMonoForum {
        long payStars;
    }

    private static class FakePhotoSize {
        int size;
    }

    private static final class FakePhotoSizeProgressive extends FakePhotoSize {
        ArrayList<Integer> sizes = new ArrayList<>();
    }

    private static class FakeInputUser {
        long user_id;
        long access_hash;

        FakeInputUser(long userId, long accessHash) {
            this.user_id = userId;
            this.access_hash = accessHash;
        }
    }

    private static final class TL_inputUserSelf {}

    private static final class TL_inputUserEmpty extends FakeInputUser {
        TL_inputUserEmpty() {
            super(0L, 0L);
        }
    }

    private static final class FakePeer {
        long user_id;
        long channel_id;
        long chat_id;
    }

    private static final class FakeFwdHeader {
        FakePeer from_id;
        String from_name;
        String post_author;
    }

    private static final class FakeUser {
        String first_name;
        String last_name;
        String username;

        FakeUser(String firstName, String lastName, String username) {
            this.first_name = firstName;
            this.last_name = lastName;
            this.username = username;
        }
    }

    private static final class FakeChat {
        String title;
        String username;

        FakeChat(String title, String username) {
            this.title = title;
            this.username = username;
        }
    }

    private static final class FakeMessagesController {
        FakeUser user;
        FakeChat chat;

        @SuppressWarnings("unused")
        Object getUser(Long id) {
            return id != null && id == 777L ? user : null;
        }

        @SuppressWarnings("unused")
        Object getChat(Long id) {
            return id != null && id == 888L ? chat : null;
        }
    }

    private File writeBytes(String name, byte[] data) throws Exception {
        File f = tmpFolder.newFile(name);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
        return f;
    }

    @Test
    public void shouldAssignTopicReplySetsBothReplyToMsgAndReplyToTopMsgOnly() {
        assertTrue(ForwardAsCopyHelper.shouldAssignTopicReply(0));
        assertTrue(ForwardAsCopyHelper.shouldAssignTopicReply(1));
        assertFalse(ForwardAsCopyHelper.shouldAssignTopicReply(2));
        assertFalse(ForwardAsCopyHelper.shouldAssignTopicReply(3));
        assertFalse(ForwardAsCopyHelper.shouldAssignTopicReply(-1));
    }

    @Test
    public void extractReplyToTopMsgMatchesMessageObjectStrictly() {
        assertNull(ForwardAsCopyHelper.extractReplyToTopMsg(null));

        FakeMessageObject topicMsg = new FakeMessageObject();
        Object[] args12 = new Object[]{
                new ArrayList<>(), -100123L, false, false, true, 0, 0, topicMsg, 0, 0L, -100999L, null
        };
        assertSame(topicMsg, ForwardAsCopyHelper.extractReplyToTopMsg(args12));

        Object[] args9 = new Object[]{
                new ArrayList<>(), -100123L, false, false, true, 0, topicMsg, 0, 0L
        };
        assertSame(topicMsg, ForwardAsCopyHelper.extractReplyToTopMsg(args9));

        Object[] nonMsgAt7 = new Object[]{
                new ArrayList<>(), -100123L, false, false, true, 0, 0, Boolean.TRUE, 0, 0L, 0L, new Object()
        };
        assertNull(ForwardAsCopyHelper.extractReplyToTopMsg(nonMsgAt7));

        Object[] intLongAt7 = new Object[]{
                new ArrayList<>(), -100123L, false, false, true, 0, 0, 42, 0L
        };
        assertNull(ForwardAsCopyHelper.extractReplyToTopMsg(intLongAt7));
    }

    @Test
    public void extractMonoForumPeerDistinguishesPayStarsAndMonoForumArgs() {
        assertEquals(0L, ForwardAsCopyHelper.extractMonoForumPeer(null));

        Object[] args6 = new Object[]{new ArrayList<>(), -100123L, false, false, true, 0};
        assertEquals(0L, ForwardAsCopyHelper.extractMonoForumPeer(args6));

        Object[] args7 = new Object[]{new ArrayList<>(), -100123L, false, false, true, 0, -200555L};
        assertEquals(-200555L, ForwardAsCopyHelper.extractMonoForumPeer(args7));

        Object[] args9WithPayStars = new Object[]{
                new ArrayList<>(), -100123L, false, false, true, 0, null, 0, 100L
        };
        assertEquals(0L, ForwardAsCopyHelper.extractMonoForumPeer(args9WithPayStars));

        Object[] args12 = new Object[]{
                new ArrayList<>(), -100123L, false, false, true, 0, 0, null, 0, 50L, -300777L, null
        };
        assertEquals(-300777L, ForwardAsCopyHelper.extractMonoForumPeer(args12));
    }

    @Test
    public void applyMonoForumPeerSetsFieldWhenPresentAndIgnoresZeroOrMissing() {
        DummySendMessageParams params = new DummySendMessageParams();
        ForwardAsCopyHelper.applyMonoForumPeer(params, 0L);
        assertEquals(0L, params.monoForumPeer);

        ForwardAsCopyHelper.applyMonoForumPeer(params, -100888L);
        assertEquals(-100888L, params.monoForumPeer);

        DummyParamsWithoutMonoForum noFieldParams = new DummyParamsWithoutMonoForum();
        ForwardAsCopyHelper.applyMonoForumPeer(noFieldParams, -100888L);
        assertEquals(0L, noFieldParams.payStars);

        ForwardAsCopyHelper.applyMonoForumPeer(null, -100888L);
    }

    @Test
    public void isCompletePhotoFileValidatesJpegPngWebpGifAndExpectedSize() throws Exception {
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(null, 0L));

        byte[] truncatedJpeg = new byte[]{
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01, 0x02, 0x03
        };
        File truncJpegFile = writeBytes("trunc.jpg", truncatedJpeg);
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(truncJpegFile, 0L));

        byte[] completeJpeg = new byte[]{
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01,
                (byte) 0xFF, (byte) 0xD9, 0x00, 0x00
        };
        File okJpegFile = writeBytes("ok.jpg", completeJpeg);
        assertTrue(ForwardAsCopyHelper.isCompletePhotoFile(okJpegFile, completeJpeg.length));
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(okJpegFile, completeJpeg.length + 1));

        File tempJpegFile = writeBytes("partial.jpg.temp", completeJpeg);
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(tempJpegFile, 0L));
        File preloadJpegFile = writeBytes("partial.jpg.preload", completeJpeg);
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(preloadJpegFile, 0L));

        byte[] truncPng = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 1, 2, 3};
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(writeBytes("trunc.png", truncPng), 0L));
        byte[] okPng = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 'I', 'E', 'N', 'D', 0, 0, 0, 0};
        assertTrue(ForwardAsCopyHelper.isCompletePhotoFile(writeBytes("ok.png", okPng), okPng.length));

        // RIFF header declaring 20 bytes payload -> total file must be >= 28 bytes
        byte[] truncWebp = new byte[]{'R', 'I', 'F', 'F', 20, 0, 0, 0, 'W', 'E', 'B', 'P', 0, 0, 0, 0};
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(writeBytes("trunc.webp", truncWebp), 0L));
        byte[] okWebp = new byte[28];
        System.arraycopy(truncWebp, 0, okWebp, 0, truncWebp.length);
        assertTrue(ForwardAsCopyHelper.isCompletePhotoFile(writeBytes("ok.webp", okWebp), 28L));

        byte[] truncGif = new byte[]{'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0};
        assertFalse(ForwardAsCopyHelper.isCompletePhotoFile(writeBytes("trunc.gif", truncGif), 0L));
        byte[] okGif = new byte[]{'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0x3B};
        assertTrue(ForwardAsCopyHelper.isCompletePhotoFile(writeBytes("ok.gif", okGif), okGif.length));
    }

    @Test
    public void isCompleteDocumentFileChecksTempSuffixAndExpectedSize() throws Exception {
        byte[] data = new byte[128];
        File okDoc = writeBytes("doc.pdf", data);
        assertTrue(ForwardAsCopyHelper.isCompleteDocumentFile(okDoc, 128L));
        assertTrue(ForwardAsCopyHelper.isCompleteDocumentFile(okDoc, 0L));
        assertFalse(ForwardAsCopyHelper.isCompleteDocumentFile(okDoc, 129L));
        assertFalse(ForwardAsCopyHelper.isCompleteDocumentFile(writeBytes("doc.pdf.temp", data), 0L));
        assertFalse(ForwardAsCopyHelper.isCompleteDocumentFile(writeBytes("doc.pdf.preload", data), 0L));
        assertFalse(ForwardAsCopyHelper.isCompleteDocumentFile(writeBytes("empty.pdf", new byte[0]), 0L));
    }

    @Test
    public void getExpectedPhotoSizeBytesPrefersProgressiveFinalSize() {
        FakePhotoSize plain = new FakePhotoSize();
        plain.size = 45_000;
        assertEquals(45_000L, ForwardAsCopyHelper.getExpectedPhotoSizeBytes(plain));

        FakePhotoSizeProgressive prog = new FakePhotoSizeProgressive();
        prog.size = 12_000;
        prog.sizes.addAll(Arrays.asList(4_000, 18_000, 96_500));
        assertEquals(96_500L, ForwardAsCopyHelper.getExpectedPhotoSizeBytes(prog));

        assertEquals(0L, ForwardAsCopyHelper.getExpectedPhotoSizeBytes(null));
    }

    @Test
    public void buildPrepareSendingPhotoArgsPopulatesOriginalPathAndScheduleAcrossVariants() {
        FakeAccountInstance acc = new FakeAccountInstance();
        FakeMessageObject topic = new FakeMessageObject();
        ArrayList<Object> ents = new ArrayList<>();

        // Official Telegram 13.4.5 (23 args, 2 ints: ttl, scheduleDate)
        Class<?>[] tg1345 = new Class<?>[]{
                FakeAccountInstance.class, String.class, String.class, Uri.class, long.class,
                FakeMessageObject.class, FakeMessageObject.class, Object.class,
                ArrayList.class, ArrayList.class, Object.class,
                int.class, FakeMessageObject.class, Object.class,
                boolean.class, int.class, boolean.class, CharSequence.class,
                Object.class, long.class, long.class, long.class, Object.class
        };
        Object[] argsTg = ForwardAsCopyHelper.buildPrepareSendingPhotoArgs(
                tg1345, acc, "/cache/img.jpg", -100123L, topic, -100777L, "cap", ents, true, 1700000, 3600);
        assertSame(acc, argsTg[0]);
        assertEquals("/cache/img.jpg", argsTg[1]);
        assertEquals("/cache/img.jpg", argsTg[2]);
        assertEquals(-100123L, argsTg[4]);
        assertSame(topic, argsTg[5]);
        assertSame(topic, argsTg[6]);
        assertSame(ents, argsTg[8]);
        assertNull(argsTg[9]);
        assertEquals(0, argsTg[11]); // ttl
        assertNull(argsTg[12]); // 3rd MessageObject must NOT get topic
        assertEquals(Boolean.TRUE, argsTg[14]); // notify
        assertEquals(1700000, argsTg[15]); // scheduleDate
        assertEquals(Boolean.FALSE, argsTg[16]); // forceDocument
        assertEquals("cap", argsTg[17]);
        assertEquals(0L, argsTg[19]); // effectId
        assertEquals(0L, argsTg[20]); // payStars
        assertEquals(-100777L, argsTg[21]); // monoForumPeer

        // Fork variant with 4 ints (ttl, scheduleDate, scheduleRepeat, quickReply)
        Class<?>[] forkVariant = new Class<?>[]{
                FakeAccountInstance.class, String.class, String.class, Uri.class, long.class,
                FakeMessageObject.class, FakeMessageObject.class, Object.class, Object.class,
                ArrayList.class, ArrayList.class, Object.class,
                int.class, FakeMessageObject.class, Object.class,
                boolean.class, int.class, int.class, int.class, boolean.class, CharSequence.class,
                Object.class, long.class, long.class, long.class, Object.class
        };
        Object[] argsFork = ForwardAsCopyHelper.buildPrepareSendingPhotoArgs(
                forkVariant, acc, "/cache/img2.jpg", 42L, topic, -555L, "hello", ents, false, 999, 7200);
        assertEquals("/cache/img2.jpg", argsFork[1]);
        assertEquals("/cache/img2.jpg", argsFork[2]);
        assertEquals(Boolean.FALSE, argsFork[15]); // notify
        assertEquals(999, argsFork[16]); // scheduleDate
        assertEquals(7200, argsFork[17]); // scheduleRepeat
        assertEquals(0, argsFork[18]); // quickReply
        assertEquals("hello", argsFork[20]);
        assertEquals(-555L, argsFork[24]); // monoForumPeer
    }

    @Test
    public void unsupportedMediaWithoutFallbackTextReportsSendFailed() {
        assertEquals(
                ForwardAsCopyHelper.RESULT_SEND_FAILED,
                ForwardAsCopyHelper.classifyUnsupportedFallbackResult(true, false));
        assertEquals(
                ForwardAsCopyHelper.RESULT_OK,
                ForwardAsCopyHelper.classifyUnsupportedFallbackResult(true, true));
        assertEquals(
                ForwardAsCopyHelper.RESULT_OK,
                ForwardAsCopyHelper.classifyUnsupportedFallbackResult(false, false));
    }

    @Test
    public void isValidInputUserRejectsEmptyAndMissingAccessHash() {
        assertFalse(ForwardAsCopyHelper.isValidInputUser(null));
        assertTrue(ForwardAsCopyHelper.isValidInputUser(new TL_inputUserSelf()));
        assertFalse(ForwardAsCopyHelper.isValidInputUser(new TL_inputUserEmpty()));
        assertFalse(ForwardAsCopyHelper.isValidInputUser(new FakeInputUser(12345L, 0L)));
        assertFalse(ForwardAsCopyHelper.isValidInputUser(new FakeInputUser(0L, 98765L)));
        assertTrue(ForwardAsCopyHelper.isValidInputUser(new FakeInputUser(12345L, 98765L)));
    }

    @Test
    public void resolveForwardedSenderHandlesUserChannelAndHiddenFromName() {
        assertNull(ForwardAsCopyHelper.resolveForwardedSender(null, null));

        FakeMessagesController mc = new FakeMessagesController();
        FakeUser alice = new FakeUser("Alice", "Smith", "alice_pub");
        FakeChat news = new FakeChat("Daily News", "dailynews");
        mc.user = alice;
        mc.chat = news;

        // 1. Hidden-account forward (from_name only, no from_id) -> plain name, no broken user link
        FakeFwdHeader hidden = new FakeFwdHeader();
        hidden.from_name = "  Hidden Author  ";
        ForwardAsCopyHelper.ResolvedSender hiddenRes = ForwardAsCopyHelper.resolveForwardedSender(mc, hidden);
        assertNotNull(hiddenRes);
        assertEquals("Hidden Author", hiddenRes.name);
        assertNull(hiddenRes.url);
        assertNull(hiddenRes.user);

        // 2. Forwarded from a user peer
        FakeFwdHeader fromUser = new FakeFwdHeader();
        fromUser.from_id = new FakePeer();
        fromUser.from_id.user_id = 777L;
        ForwardAsCopyHelper.ResolvedSender userRes = ForwardAsCopyHelper.resolveForwardedSender(mc, fromUser);
        assertNotNull(userRes);
        assertEquals("Alice Smith", userRes.name);
        assertEquals("https://t.me/alice_pub", userRes.url);
        assertSame(alice, userRes.user);

        // 3. Forwarded from a channel peer
        FakeFwdHeader fromChan = new FakeFwdHeader();
        fromChan.from_id = new FakePeer();
        fromChan.from_id.channel_id = 888L;
        ForwardAsCopyHelper.ResolvedSender chanRes = ForwardAsCopyHelper.resolveForwardedSender(mc, fromChan);
        assertNotNull(chanRes);
        assertEquals("Daily News", chanRes.name);
        assertEquals("https://t.me/dailynews", chanRes.url);
        assertNull(chanRes.user);

        // 4. Blank from_name yields null so caller falls back cleanly
        FakeFwdHeader blank = new FakeFwdHeader();
        blank.from_name = "   ";
        assertNull(ForwardAsCopyHelper.resolveForwardedSender(mc, blank));
    }
}
