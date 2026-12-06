package com.magiii.televipnext.features.messages;

import com.magiii.televipnext.virtuals.messenger.MessagesStorage;
import com.magiii.televipnext.virtuals.messenger.NotificationCenter;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
}
