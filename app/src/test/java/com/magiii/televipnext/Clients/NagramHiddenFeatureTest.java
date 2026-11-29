package com.magiii.televipnext.Clients;

import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.xposed.XposedCompat;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NagramHiddenFeatureTest {

    @After
    public void resetBackend() throws Exception {
        Field f = XposedCompat.class.getDeclaredField("backend");
        f.setAccessible(true);
        f.set(null, null);
    }

    @SuppressWarnings("unused")
    private static class FakeConfigItem {
        private final String key;
        boolean value;

        FakeConfigItem(String key, boolean initial) {
            this.key = key;
            this.value = initial;
        }

        public void setConfigBool(boolean v) {
            this.value = v;
        }
    }

    @SuppressWarnings("unused")
    private static class CollectionBackedNaConfig {
        static final FakeConfigItem OTHER = new FakeConfigItem("DisableStories", false);
        static final FakeConfigItem HIDDEN = new FakeConfigItem("ShowHiddenFeature", false);
        static final List<FakeConfigItem> CONFIGS = new ArrayList<>(Arrays.asList(OTHER, HIDDEN));
    }

    @SuppressWarnings("unused")
    private static class DirectFieldNaConfig {
        static final FakeConfigItem OTHER = new FakeConfigItem("DisableStories", false);
        static final FakeConfigItem HIDDEN = new FakeConfigItem("ShowHiddenFeature", false);
    }

    @SuppressWarnings("unused")
    private static class MissingItemNaConfig {
        static final List<FakeConfigItem> CONFIGS =
                new ArrayList<>(Arrays.asList(new FakeConfigItem("DisableStories", false)));
    }

    @SuppressWarnings("unused")
    private static class AmbiguousSetterItem {
        private final String key = "ShowHiddenFeature";

        public void a(boolean v) {}

        public void b(boolean v) {}
    }

    @SuppressWarnings("unused")
    private static class AmbiguousNaConfig {
        static final AmbiguousSetterItem HIDDEN = new AmbiguousSetterItem();
    }

    @Test
    public void unlocksShowHiddenFeatureInsideStaticCollection() {
        CollectionBackedNaConfig.HIDDEN.value = false;
        CollectionBackedNaConfig.OTHER.value = false;

        assertTrue(Nagram.enableHiddenFeatureOnConfigClass(CollectionBackedNaConfig.class));
        assertTrue(CollectionBackedNaConfig.HIDDEN.value);
        assertFalse(CollectionBackedNaConfig.OTHER.value);
    }

    @Test
    public void unlocksShowHiddenFeatureFromDirectStaticField() {
        DirectFieldNaConfig.HIDDEN.value = false;
        DirectFieldNaConfig.OTHER.value = false;

        assertTrue(Nagram.enableHiddenFeatureOnConfigClass(DirectFieldNaConfig.class));
        assertTrue(DirectFieldNaConfig.HIDDEN.value);
        assertFalse(DirectFieldNaConfig.OTHER.value);
    }

    @Test
    public void returnsFalseWhenMissingNullOrAmbiguous() {
        assertFalse(Nagram.enableHiddenFeatureOnConfigClass(null));
        assertFalse(Nagram.enableHiddenFeatureOnConfigClass(MissingItemNaConfig.class));
        assertFalse(Nagram.enableHiddenFeatureOnConfigClass(AmbiguousNaConfig.class));
    }

    private static class BaseStub {
        final int tag;

        BaseStub(int tag) {
            this.tag = tag;
        }
    }

    private static class DerivedStub extends BaseStub {
        DerivedStub(int tag) {
            super(tag);
        }
    }

    @Test
    public void xposedCompatNewInstanceSpecialDispatchesToBackendAndHandlesNull() throws Throwable {
        Constructor<?> superCtor = BaseStub.class.getDeclaredConstructor(int.class);
        assertNull(XposedCompat.newInstanceSpecial(superCtor, DerivedStub.class, 42));

        Constructor<?>[] seenCtor = new Constructor<?>[1];
        Class<?>[] seenSub = new Class<?>[1];
        Object[] seenArgs = new Object[1];
        DerivedStub expected = new DerivedStub(42);

        XposedCompat.setBackend(new XposedCompat.Backend() {
            @Override
            public void hookMethod(Method method, BaseMethodHook callback) {}

            @Override
            public Object newInstanceSpecial(Constructor<?> sc, Class<?> subClass, Object... args) {
                seenCtor[0] = sc;
                seenSub[0] = subClass;
                seenArgs[0] = args;
                return expected;
            }

            @Override
            public void log(int priority, String tag, String msg) {}

            @Override
            public void log(int priority, String tag, String msg, Throwable tr) {}
        });

        Object actual = XposedCompat.newInstanceSpecial(superCtor, DerivedStub.class, 42);
        assertSame(expected, actual);
        assertSame(superCtor, seenCtor[0]);
        assertSame(DerivedStub.class, seenSub[0]);
        assertEquals(42, ((Object[]) seenArgs[0])[0]);
    }
}
