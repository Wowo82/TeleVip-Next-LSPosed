package com.magiii.televipnext.virtuals.ui;

import org.junit.Test;

import java.lang.reflect.Method;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class ChatActivityScrollTest {

    static class StandardChat {
        public void scrollToMessageId(int id, int fromId, boolean select, int loadIdx, boolean forceScroll, int pinned) {}
    }

    static class ReorderedChat {
        public void H(int id, int fromId, int loadIdx, int pinned, boolean select, boolean forceScroll) {}
    }

    static class NineArgCoreChat {
        public void sb(int id, int fromId, boolean select, int loadIdx, boolean forceScroll, int pinned,
                       Integer topic, byte[] extra, Runnable cb) {}
    }

    @Test
    public void findsStandardAndReorderedAndNineArgScrollMethods() {
        Method m1 = ChatActivity.findScrollToMessageIdMethod(StandardChat.class, "scrollToMessageId");
        assertNotNull(m1);
        assertEquals("scrollToMessageId", m1.getName());
        assertArrayEquals(
                new Object[]{42, 0, true, 0, true, 0},
                ChatActivity.buildScrollToMessageIdArgs(m1.getParameterTypes(), 42, 0, true, 0, true, 0));

        Method m2 = ChatActivity.findScrollToMessageIdMethod(ReorderedChat.class, "H");
        assertNotNull(m2);
        assertEquals("H", m2.getName());
        assertArrayEquals(
                new Object[]{42, 10, 2, 99, true, false},
                ChatActivity.buildScrollToMessageIdArgs(m2.getParameterTypes(), 42, 10, true, 2, false, 99));

        Method m3 = ChatActivity.findScrollToMessageIdMethod(NineArgCoreChat.class, "sb");
        assertNotNull(m3);
        assertEquals("sb", m3.getName());
        assertArrayEquals(
                new Object[]{1, 0, true, 0, true, 0, null, null, null},
                ChatActivity.buildScrollToMessageIdArgs(m3.getParameterTypes(), 1, 0, true, 0, true, 0));

        assertNull(ChatActivity.findScrollToMessageIdMethod(ReorderedChat.class, "missingMethod"));
    }

    static class JumpDateChat {
        public void jumpToDate(int date) {}
    }

    static class ObfuscatedJumpDateChat {
        public void k8(int date) {}
    }

    static class SubObfuscatedChat extends ObfuscatedJumpDateChat {}

    static class SubReorderedChat extends ReorderedChat {}

    @Test
    public void findsJumpToDateMethods() {
        Method m1 = ChatActivity.findJumpToDateMethod(JumpDateChat.class, "jumpToDate");
        assertNotNull(m1);
        assertEquals("jumpToDate", m1.getName());

        Method m2 = ChatActivity.findJumpToDateMethod(ObfuscatedJumpDateChat.class, "k8");
        assertNotNull(m2);
        assertEquals("k8", m2.getName());

        Method m3 = ChatActivity.findJumpToDateMethod(SubObfuscatedChat.class, "k8");
        assertNotNull(m3);
        assertEquals("k8", m3.getName());

        Method m4 = ChatActivity.findScrollToMessageIdMethod(SubReorderedChat.class, "H");
        assertNotNull(m4);
        assertEquals("H", m4.getName());

        assertNull(ChatActivity.findJumpToDateMethod(ObfuscatedJumpDateChat.class, "missingMethod"));
    }
}
