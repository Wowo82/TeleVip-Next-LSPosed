package com.magiii.televipnext.settings.hook;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class SettingsHookTest {

    @Test
    public void pickShadowViewType_ignoresFactoryAccountCellsWhenUserHasManyAccounts() {
        Integer result = SettingsHook.pickShadowViewType(
                Arrays.asList(10001, 10001, 10001, 10001, 10001, 38, 7, 7, 7),
                7);

        assertEquals(Integer.valueOf(7), result);
    }

    @Test
    public void pickShadowViewType_ignoresFactoryViewTypesEvenOnTieWithoutPrecedingHint() {
        Integer result = SettingsHook.pickShadowViewType(
                Arrays.asList(10001, 10001, 10001, 10001, 7, 7, 7, 7),
                null);

        assertEquals(Integer.valueOf(7), result);
    }

    @Test
    public void pickShadowViewType_prefersPrecedingViewTypeOnBuiltinTieAndSmallerOtherwise() {
        assertEquals(
                Integer.valueOf(28),
                SettingsHook.pickShadowViewType(Arrays.asList(28, 7, 28, 7), 28));
        assertEquals(
                Integer.valueOf(7),
                SettingsHook.pickShadowViewType(Arrays.asList(28, 7, 28, 7), null));
    }

    @Test
    public void pickShadowViewType_returnsNullWhenOnlyFactoryOrNonPositiveViewTypesExist() {
        assertNull(SettingsHook.pickShadowViewType(
                Arrays.asList(-4, 0, 1000, 10000, 10001),
                10001));
    }
}
