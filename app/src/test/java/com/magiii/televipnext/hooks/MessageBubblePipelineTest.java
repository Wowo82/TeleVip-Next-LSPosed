package com.magiii.televipnext.hooks;

import android.view.View;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class MessageBubblePipelineTest {

    @Test
    public void computeScaledAlphaAndEffectiveOpacityCombineModifiersSafely() {
        assertEquals(255, MessageBubblePipeline.computeScaledAlpha(255, 100));
        assertEquals(204, MessageBubblePipeline.computeScaledAlpha(255, 80));
        assertEquals(0, MessageBubblePipeline.computeScaledAlpha(255, 0));
        assertEquals(128, MessageBubblePipeline.computeScaledAlpha(255, 50));
        assertEquals(255, MessageBubblePipeline.computeScaledAlpha(300, 120));

        List<MessageBubblePipeline.BubblePaintModifier> mods = Arrays.asList(
                () -> 90,
                () -> 65,
                () -> 100
        );
        assertEquals(65, MessageBubblePipeline.resolveEffectiveBubbleOpacity(mods));
        assertEquals(100, MessageBubblePipeline.resolveEffectiveBubbleOpacity(Collections.emptyList()));
    }

    @Test
    public void computeSurfaceStateKeyChangesWhenOpacityOrDecoratorAccentChanges() {
        final int[] opacity = {100};
        final int[] accent = {0};

        List<MessageBubblePipeline.BubblePaintModifier> mods = Collections.singletonList(() -> opacity[0]);
        List<MessageBubblePipeline.BubbleBackgroundDecorator> decors = Collections.singletonList(
                new MessageBubblePipeline.BubbleBackgroundDecorator() {
                    @Override
                    public boolean shouldDecorate(View cell, Object messageObject) {
                        return accent[0] != 0;
                    }

                    @Override
                    public int getDecorationStateKey(View cell, Object messageObject) {
                        return accent[0];
                    }

                    @Override
                    public void onBubbleBackgroundDrawn(MessageBubblePipeline.BubbleSurface surface) {}
                });

        int base = MessageBubblePipeline.computeSurfaceStateKey(mods, decors, null, null);

        accent[0] = 0xFFE53935;
        int deletedRed = MessageBubblePipeline.computeSurfaceStateKey(mods, decors, null, null);
        assertNotEquals("Live deleted highlight must change surface state key", base, deletedRed);

        accent[0] = 0xFF1E88E5;
        int deletedBlue = MessageBubblePipeline.computeSurfaceStateKey(mods, decors, null, null);
        assertNotEquals("Changing deleted accent color must change surface state key", deletedRed, deletedBlue);

        opacity[0] = 75;
        int glassDeletedBlue = MessageBubblePipeline.computeSurfaceStateKey(mods, decors, null, null);
        assertNotEquals("Changing bubble opacity must change surface state key", deletedBlue, glassDeletedBlue);
    }

    @Test
    public void isColorDarkForForegroundHandlesTelegramLightClassicBlueAndNightBubbles() {
        // Light bubbles -> dark foreground text
        assertFalse("Day white incoming bubble", MessageBubblePipeline.isColorDarkForForeground(0xFFFFFFFF));
        assertFalse("Classic pastel green outgoing bubble", MessageBubblePipeline.isColorDarkForForeground(0xFFEEFFDE));
        assertFalse("Mint pastel outgoing bubble", MessageBubblePipeline.isColorDarkForForeground(0xFFE1FFC7));

        // Saturated / dark bubbles -> light foreground text
        assertTrue("Telegram Day Blue gradient top", MessageBubblePipeline.isColorDarkForForeground(0xFF64B5F6));
        assertTrue("Telegram Day Blue outgoing", MessageBubblePipeline.isColorDarkForForeground(0xFF40A7E3));
        assertTrue("Night Dark Blue incoming", MessageBubblePipeline.isColorDarkForForeground(0xFF182533));
        assertTrue("Night Dark Blue outgoing", MessageBubblePipeline.isColorDarkForForeground(0xFF2B5278));
        assertTrue("Custom purple gradient outgoing", MessageBubblePipeline.isColorDarkForForeground(0xFF7048E8));
    }
}
