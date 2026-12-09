package com.magiii.televipnext.features.other;

import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StoryPostingPremiumGuardTest {

    static class FakeSendStory {
        int flags;
        int period;
        Object peer;
    }

    static class FakeChannelPeer {}

    static class FakeSelfPeer {}

    static class FakeCaptionStory {}

    static class FakeMergedClickLambda {
        byte caseId;
        Object arg0;
        Object arg1;
    }

    @Test
    public void realPremiumScopeIsReentrantAndNeverUnderflows() {
        assertFalse(TelePremium.isInRealPremiumScope());

        TelePremium.enterRealPremiumScope();
        assertTrue(TelePremium.isInRealPremiumScope());

        TelePremium.enterRealPremiumScope();
        assertTrue(TelePremium.isInRealPremiumScope());

        TelePremium.exitRealPremiumScope();
        assertTrue(TelePremium.isInRealPremiumScope());

        TelePremium.exitRealPremiumScope();
        assertFalse(TelePremium.isInRealPremiumScope());

        // Extra exit calls never underflow below 0
        TelePremium.exitRealPremiumScope();
        assertFalse(TelePremium.isInRealPremiumScope());
    }

    @Test
    public void sanitizesNonDefaultPersonalStoryPeriodAndClearsFlagBit3() {
        FakeSendStory req = new FakeSendStory();
        req.peer = new FakeSelfPeer();
        req.flags = StoryPostingPremiumGuard.TL_SEND_STORY_FLAG_PERIOD | 1; // period + caption
        req.period = 43200; // 12h

        boolean changed = StoryPostingPremiumGuard.sanitizePersonalStoryPeriod(
                req, "flags", "period", "peer", p -> p instanceof FakeChannelPeer);

        assertTrue(changed);
        assertEquals(1, req.flags);
        assertEquals(StoryPostingPremiumGuard.DEFAULT_STORY_PERIOD_SECONDS, req.period);
    }

    @Test
    public void leavesDefault24hAndChannelStoryPeriodsUntouched() {
        FakeSendStory defaultReq = new FakeSendStory();
        defaultReq.peer = new FakeSelfPeer();
        defaultReq.flags = StoryPostingPremiumGuard.TL_SEND_STORY_FLAG_PERIOD | 1;
        defaultReq.period = 86400;

        assertFalse(StoryPostingPremiumGuard.sanitizePersonalStoryPeriod(
                defaultReq, "flags", "period", "peer", p -> p instanceof FakeChannelPeer));
        assertEquals(StoryPostingPremiumGuard.TL_SEND_STORY_FLAG_PERIOD | 1, defaultReq.flags);
        assertEquals(86400, defaultReq.period);

        FakeSendStory channelReq = new FakeSendStory();
        channelReq.peer = new FakeChannelPeer();
        channelReq.flags = StoryPostingPremiumGuard.TL_SEND_STORY_FLAG_PERIOD | 4;
        channelReq.period = 172800; // 48h on a boosted channel

        assertFalse(StoryPostingPremiumGuard.sanitizePersonalStoryPeriod(
                channelReq, "flags", "period", "peer", p -> p instanceof FakeChannelPeer));
        assertEquals(StoryPostingPremiumGuard.TL_SEND_STORY_FLAG_PERIOD | 4, channelReq.flags);
        assertEquals(172800, channelReq.period);
    }

    @Test
    public void holdsInstanceOfFiltersMergedLambdaReceiversSafely() {
        Field[] fields = StoryPostingPremiumGuard.collectReferenceFields(FakeMergedClickLambda.class);
        assertEquals(2, fields.length);

        FakeMergedClickLambda unrelated = new FakeMergedClickLambda();
        unrelated.caseId = 3;
        unrelated.arg0 = "unrelated";
        unrelated.arg1 = new Object();
        assertFalse(StoryPostingPremiumGuard.holdsInstanceOf(unrelated, fields, FakeCaptionStory.class));

        FakeMergedClickLambda storyClick = new FakeMergedClickLambda();
        storyClick.caseId = 7;
        storyClick.arg0 = new FakeCaptionStory();
        assertTrue(StoryPostingPremiumGuard.holdsInstanceOf(storyClick, fields, FakeCaptionStory.class));

        assertFalse(StoryPostingPremiumGuard.holdsInstanceOf(null, fields, FakeCaptionStory.class));
    }
}
