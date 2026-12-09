package com.magiii.televipnext.Clients;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClientManagerTest {

    @Test
    public void supportedClientsCoverEveryEnumWithoutDuplicatesOrBlankFields() {
        List<ClientManager.Client> official = ClientManager.getSupportedClients(true);
        List<ClientManager.Client> thirdParty = ClientManager.getSupportedClients(false);

        assertEquals(3, official.size());
        assertEquals(ClientManager.Client.Telegram, official.get(0));
        assertEquals(ClientManager.Client.TelegramWeb, official.get(1));
        assertEquals(ClientManager.Client.TelegramBeta, official.get(2));

        assertEquals(ClientManager.Client.values().length, official.size() + thirdParty.size());

        Set<String> pkgs = new HashSet<>();
        for (ClientManager.Client c : ClientManager.Client.values()) {
            assertFalse("Blank package for " + c.name(), c.getPackageName().trim().isEmpty());
            assertFalse("Blank displayName for " + c.name(), c.getDisplayName().trim().isEmpty());
            assertTrue("Duplicate package: " + c.getPackageName(), pkgs.add(c.getPackageName()));
            assertFalse("maxTestedVersion must not retain v prefix for " + c.name(),
                    c.getMaxTestedVersion().startsWith("v") || c.getMaxTestedVersion().startsWith("V"));
        }

        // Verify third-party list is sorted case-insensitively by display name
        for (int i = 1; i < thirdParty.size(); i++) {
            String prev = thirdParty.get(i - 1).getDisplayName().toLowerCase();
            String curr = thirdParty.get(i).getDisplayName().toLowerCase();
            assertTrue("Expected alphabetical order: " + prev + " <= " + curr, prev.compareTo(curr) <= 0);
        }
    }

    @Test
    public void normalizeVersionStripsPrefixAndWhitespace() {
        assertEquals("13.4.0", ClientManager.normalizeVersion("v13.4.0"));
        assertEquals("13.4.0", ClientManager.normalizeVersion(" V 13.4.0 "));
        assertEquals("13.2.2.2", ClientManager.normalizeVersion("13.2.2.2"));
        assertEquals("", ClientManager.normalizeVersion("  "));
        assertEquals("", ClientManager.normalizeVersion(null));
    }

    @Test
    public void verifiedMaxVersionsMatchDocumentedClients() {
        assertEquals("13.4.5", ClientManager.Client.Telegram.getMaxTestedVersion());
        assertEquals("13.4.6", ClientManager.Client.TelegramWeb.getMaxTestedVersion());
        assertEquals("13.4.5", ClientManager.Client.TelegramBeta.getMaxTestedVersion());
        assertEquals("13.4.3.0", ClientManager.Client.TelegramPlus.getMaxTestedVersion());
        assertEquals("13.2.2", ClientManager.Client.Nagram.getMaxTestedVersion());
        assertEquals("13.2.2", ClientManager.Client.Cherrygram.getMaxTestedVersion());
        assertEquals("13.4.4", ClientManager.Client.Nekogram.getMaxTestedVersion());
        assertEquals("13.2.2.2", ClientManager.Client.Telegraph.getMaxTestedVersion());
        assertEquals("13.2.3.0", ClientManager.Client.forkgram.getMaxTestedVersion());
        assertEquals("13.4.7.0", ClientManager.Client.forkgramBeta.getMaxTestedVersion());
        assertEquals("org.forkclient.messenger.beta", ClientManager.Client.forkgramBeta.getPackageName());
        assertEquals("13.3.1.0", ClientManager.Client.ForkgramClassic.getMaxTestedVersion());
        assertEquals("org.forkgram.classic", ClientManager.Client.ForkgramClassic.getPackageName());
        assertTrue(ClientManager.isForkgramFamily(ClientManager.Client.forkgram));
        assertTrue(ClientManager.isForkgramFamily(ClientManager.Client.forkgramBeta));
        assertTrue(ClientManager.isForkgramFamily(ClientManager.Client.ForkgramClassic));
        assertFalse(ClientManager.isForkgramFamily(ClientManager.Client.Telegram));
        assertEquals("13.2.2-2", ClientManager.Client.Momogram.getMaxTestedVersion());
        assertEquals("13.2.2", ClientManager.Client.iMe.getMaxTestedVersion());
        assertEquals("13.2.2", ClientManager.Client.iMeWeb.getMaxTestedVersion());
        assertEquals("13.2.2", ClientManager.Client.NagramXF.getMaxTestedVersion());
        assertEquals("1.66.1", ClientManager.Client.Nicegram.getMaxTestedVersion());
        assertEquals("13.3.2", ClientManager.Client.XPlus.getMaxTestedVersion());
        assertEquals("1.9.0.5.0", ClientManager.Client.Turrit.getMaxTestedVersion());
        assertEquals("13.4.3.0.2", ClientManager.Client.Mercurygram.getMaxTestedVersion());
        assertEquals("13.2.2", ClientManager.Client.ExteraGram.getMaxTestedVersion());
        assertEquals("13.4.0", ClientManager.Client.EntinyGram.getMaxTestedVersion());
        assertEquals("ua.entaytion.entinygram", ClientManager.Client.EntinyGram.getPackageName());
    }
}
