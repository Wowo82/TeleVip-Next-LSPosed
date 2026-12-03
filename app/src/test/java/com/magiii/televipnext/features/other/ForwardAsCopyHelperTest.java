package com.magiii.televipnext.features.other;

import org.junit.Test;

import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ForwardAsCopyHelperTest {

    private static final class FakeMessageObject {}

    private static final class DummySendMessageParams {
        long monoForumPeer;
    }

    private static final class DummyParamsWithoutMonoForum {
        long payStars;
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
}
