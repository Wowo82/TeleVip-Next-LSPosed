package com.magiii.televipnext.features.ui;

import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.Configs.NativeConfigBinding;
import com.magiii.televipnext.Configs.NativeFeatureRegistry;
import com.magiii.televipnext.Configs.NativeFeatureTarget;
import com.magiii.televipnext.Configs.NativeMappingKeys;
import com.magiii.televipnext.language.Keys;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DisableNextChannelTest {

    static class FakeChatActivity {
        float pullingDownOffset;
        boolean isTopic;

        @SuppressWarnings("unused")
        void animateToNextChat() {}

        @SuppressWarnings("unused")
        void G4() {}

        @SuppressWarnings("unused")
        void wrongArgs(int x) {}
    }

    static class FakeLayoutManager {
        final FakeChatActivity T;

        FakeLayoutManager(FakeChatActivity outer) {
            this.T = outer;
        }

        @SuppressWarnings("unused")
        static int n0(int dy, Object a, Object b) {
            return dy;
        }

        @SuppressWarnings("unused")
        public int scrollVerticallyBy(int dy, Object recycler, Object state) {
            return 0;
        }

        @SuppressWarnings("unused")
        public int n0(int dy, String recycler, Integer state) {
            return 0;
        }
    }

    static class FakeBoolAnimator {
        boolean lastVal;
        boolean lastAnim;

        @SuppressWarnings("unused")
        public void a(boolean value, boolean animated) {
            this.lastVal = value;
            this.lastAnim = animated;
        }
    }

    @Test
    public void shouldBlockPullUpRespectsToggleAndPreservesForumTopics() {
        assertTrue(DisableNextChannel.shouldBlockPullUp(true, false));
        assertFalse(DisableNextChannel.shouldBlockPullUp(true, true));
        assertFalse(DisableNextChannel.shouldBlockPullUp(false, false));
        assertFalse(DisableNextChannel.shouldBlockPullUp(false, true));
    }

    @Test
    public void shouldResetOffsetDetectsNonZeroValuesOnly() {
        assertFalse(DisableNextChannel.shouldResetOffset(0f));
        assertFalse(DisableNextChannel.shouldResetOffset(-0f));
        assertTrue(DisableNextChannel.shouldResetOffset(12.5f));
        assertTrue(DisableNextChannel.shouldResetOffset(-1f));
    }

    @Test
    public void findsScrollVerticallyByUnobfuscatedAndObfuscatedInstanceMethods() {
        Method raw = DisableNextChannel.findScrollVerticallyByMethod(
                FakeLayoutManager.class, "scrollVerticallyBy");
        assertNotNull(raw);
        assertEquals("scrollVerticallyBy", raw.getName());

        Method obf = DisableNextChannel.findScrollVerticallyByMethod(
                FakeLayoutManager.class, "n0");
        assertNotNull(obf);
        assertEquals("n0", obf.getName());
        assertFalse(java.lang.reflect.Modifier.isStatic(obf.getModifiers()));

        assertNull(DisableNextChannel.findScrollVerticallyByMethod(FakeLayoutManager.class, "missing"));
        assertNull(DisableNextChannel.findScrollVerticallyByMethod(null, "n0"));
    }

    @Test
    public void findsOuterChatActivityFieldByNameOrTypeFallback() throws Exception {
        Field direct = DisableNextChannel.findOuterChatActivityField(
                FakeLayoutManager.class, FakeChatActivity.class, "T");
        assertNotNull(direct);
        assertEquals("T", direct.getName());

        Field fallback = DisableNextChannel.findOuterChatActivityField(
                FakeLayoutManager.class, FakeChatActivity.class, "this$0");
        assertNotNull(fallback);
        assertEquals("T", fallback.getName());

        FakeChatActivity act = new FakeChatActivity();
        FakeLayoutManager lm = new FakeLayoutManager(act);
        assertEquals(act, fallback.get(lm));
    }

    @Test
    public void findsBoolAnimatorSetValueAndAnimateToNextChat() throws Exception {
        Method setM = DisableNextChannel.findBoolAnimatorSetValueMethod(FakeBoolAnimator.class, "a");
        assertNotNull(setM);
        FakeBoolAnimator anim = new FakeBoolAnimator();
        anim.lastVal = true;
        anim.lastAnim = true;
        setM.invoke(anim, false, false);
        assertFalse(anim.lastVal);
        assertFalse(anim.lastAnim);

        assertNotNull(DisableNextChannel.findZeroArgVoidMethod(FakeChatActivity.class, "animateToNextChat"));
        assertNotNull(DisableNextChannel.findZeroArgVoidMethod(FakeChatActivity.class, "G4"));
        assertNull(DisableNextChannel.findZeroArgVoidMethod(FakeChatActivity.class, "wrongArgs"));
    }

    @Test
    public void nativeFeatureRegistryMapsVerifiedClientsAndKeepsOthersHookActive() {
        // 8 clients with verified free native toggles
        NativeFeatureTarget cg = NativeFeatureRegistry.resolve(
                ClientManager.Client.Cherrygram, Keys.DisableNextChannel);
        assertNotNull(cg);
        assertEquals("uz.unnarsx.cherrygram.preferences.ChatsPreferencesEntry", cg.targetClassName);
        assertEquals("swipeToNext", cg.nativeScrollKey);
        assertNotNull(cg.nativeConfigBinding);
        assertEquals(NativeConfigBinding.Kind.CHERRYGRAM_DELEGATE, cg.nativeConfigBinding.kind);
        assertEquals(NativeMappingKeys.CG_DISABLE_SWIPE_TO_NEXT, cg.nativeConfigBinding.mappingKey);
        assertFalse(cg.nativeConfigBinding.inverted);

        NativeFeatureTarget extera = NativeFeatureRegistry.resolve(
                ClientManager.Client.ExteraGram, Keys.DisableNextChannel);
        assertNotNull(extera);
        assertNotNull(extera.nativeConfigBinding);
        assertEquals("getQuickTransitionForChannels", extera.nativeConfigBinding.getterMethod);
        assertEquals("setQuickTransitionForChannels", extera.nativeConfigBinding.setterMethod);
        assertTrue(extera.nativeConfigBinding.inverted);

        NativeFeatureTarget nagram = NativeFeatureRegistry.resolve(
                ClientManager.Client.Nagram, Keys.DisableNextChannel);
        assertNotNull(nagram);
        assertEquals("disableSwipeToNextChannel", nagram.nativeScrollKey);
        assertFalse(nagram.nativeConfigBinding.inverted);

        NativeFeatureTarget nagramXf = NativeFeatureRegistry.resolve(
                ClientManager.Client.NagramXF, Keys.DisableNextChannel);
        assertNotNull(nagramXf);
        assertEquals("disableSwipeToNextChannel", nagramXf.nativeScrollKey);

        NativeFeatureTarget neko = NativeFeatureRegistry.resolve(
                ClientManager.Client.Nekogram, Keys.DisableNextChannel);
        assertNotNull(neko);
        assertEquals("disableJumpToNext", neko.nativeScrollKey);
        assertEquals("disableJumpToNextChannel", neko.nativeConfigBinding.prefKey);
        assertEquals(NativeMappingKeys.NEKO_DISABLE_JUMP_TO_NEXT_CHANNEL,
                neko.nativeConfigBinding.cacheMappingKey);
        assertFalse(neko.nativeConfigBinding.inverted);

        NativeFeatureTarget momo = NativeFeatureRegistry.resolve(
                ClientManager.Client.Momogram, Keys.DisableNextChannel);
        assertNotNull(momo);
        assertEquals("disableSwipeToNextChannel", momo.nativeConfigBinding.prefKey);

        NativeFeatureTarget fork = NativeFeatureRegistry.resolve(
                ClientManager.Client.forkgram, Keys.DisableNextChannel);
        assertNotNull(fork);
        assertEquals("disableSlideToNextChannel", fork.nativeConfigBinding.prefKey);
        assertFalse(fork.nativeConfigBinding.inverted);

        NativeFeatureTarget tg = NativeFeatureRegistry.resolve(
                ClientManager.Client.Telegraph, Keys.DisableNextChannel);
        assertNotNull(tg);
        assertEquals("chat_jump_next_channel", tg.nativeConfigBinding.prefKey);
        assertTrue(tg.nativeConfigBinding.defaultValue);
        assertTrue(tg.nativeConfigBinding.inverted);
        assertEquals(NativeMappingKeys.TG_JUMP_NEXT_CHANNEL, tg.nativeConfigBinding.cacheMappingKey);

        // Clients without native equivalents remain hook-active
        ClientManager.Client[] hookActiveClients = {
                ClientManager.Client.Telegram,
                ClientManager.Client.TelegramWeb,
                ClientManager.Client.TelegramBeta,
                ClientManager.Client.iMe,
                ClientManager.Client.iMeWeb,
                ClientManager.Client.Mercurygram,
                ClientManager.Client.Nicegram,
                ClientManager.Client.Turrit,
                ClientManager.Client.EntinyGram
        };
        for (ClientManager.Client client : hookActiveClients) {
            assertNull("Expected TeleVip hook active for " + client,
                    NativeFeatureRegistry.resolve(client, Keys.DisableNextChannel));
        }
    }
}
