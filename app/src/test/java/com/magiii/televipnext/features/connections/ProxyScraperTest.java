package com.magiii.televipnext.features.connections;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ProxyScraperTest {

    // Mock nested MTProto message hierarchy mirroring TLRPC$Message -> reply_markup -> rows -> buttons -> url
    @SuppressWarnings("unused")
    private static final class MockButtonUrl {
        final String text = "Connect";
        final String url;

        MockButtonUrl(String url) {
            this.url = url;
        }
    }

    @SuppressWarnings("unused")
    private static final class MockButtonRow {
        final List<MockButtonUrl> buttons;

        MockButtonRow(MockButtonUrl... buttons) {
            this.buttons = Arrays.asList(buttons);
        }
    }

    @SuppressWarnings("unused")
    private static final class MockReplyMarkup {
        final List<MockButtonRow> rows;

        MockReplyMarkup(MockButtonRow... rows) {
            this.rows = Arrays.asList(rows);
        }
    }

    @SuppressWarnings("unused")
    private static final class MockTextUrlEntity {
        final String url;

        MockTextUrlEntity(String url) {
            this.url = url;
        }
    }

    @SuppressWarnings("unused")
    private static final class MockMessage {
        final String message;
        final List<MockTextUrlEntity> entities;
        final MockReplyMarkup reply_markup;
        MockMessage selfCycle;

        MockMessage(String message, List<MockTextUrlEntity> entities, MockReplyMarkup replyMarkup) {
            this.message = message;
            this.entities = entities;
            this.reply_markup = replyMarkup;
        }
    }

    @Test
    public void extractProxiesFromMessagesPreservesNewestFirstDeduplicatesAndHandlesCycles() {
        // MTProto messages.getHistory returns newest message at index 0
        MockMessage newest = new MockMessage(
                "Server: Unknown\nPort: 4455\n@ProxyMTProto",
                Collections.emptyList(),
                new MockReplyMarkup(new MockButtonRow(
                        new MockButtonUrl("https://t.me/proxy?server=jadaid.pspro9.co.uk&port=4455&secret=dd104462821249bd7ac519130220c25d09"),
                        new MockButtonUrl("https://t.me/proxy?server=Support.InfinityHalo.co.uk.&port=8443&secret=eeNEgYdJvXrFGRMCIMJdCQ")
                )));
        newest.selfCycle = newest; // verify cycle guard prevents infinite recursion

        MockMessage middle = new MockMessage(
                "Mirror link: tg://proxy?server=support.infinityhalo.co.uk&port=8443&secret=eeNEgYdJvXrFGRMCIMJdCQ",
                Collections.singletonList(new MockTextUrlEntity(
                        "https://telegram.me/proxy?server=91.98.97.225&port=8443&secret=eeNEgYdJvXrFGRMCIMJdCQ")),
                null);

        MockMessage oldest = new MockMessage(
                "Older proxy",
                Collections.emptyList(),
                new MockReplyMarkup(new MockButtonRow(
                        new MockButtonUrl("HTTPS://T.ME/PROXY?server=old.example.com&port=443&secret=ee11111111111111111111111111111111")
                )));

        List<ProxyScraper.ScrapedProxy> proxies = ProxyScraper.extractProxiesFromMessages(
                Arrays.asList(newest, middle, oldest), 30);

        assertEquals(4, proxies.size());
        assertEquals("jadaid.pspro9.co.uk", proxies.get(0).server);
        assertEquals(4455, proxies.get(0).port);

        // Trailing dot stripped & duplicate in middle message skipped
        assertEquals("Support.InfinityHalo.co.uk", proxies.get(1).server);
        assertEquals(8443, proxies.get(1).port);

        // Extracted from text URL entity
        assertEquals("91.98.97.225", proxies.get(2).server);

        // Mixed-case scheme/host extracted from oldest message last
        assertEquals("old.example.com", proxies.get(3).server);
        assertEquals(443, proxies.get(3).port);
    }

    @Test
    public void extractProxiesFromMessagesRespectsMaxCountAndHandlesEmptyInput() {
        assertTrue(ProxyScraper.extractProxiesFromMessages(null, 10).isEmpty());
        assertTrue(ProxyScraper.extractProxiesFromMessages(Collections.emptyList(), 10).isEmpty());

        List<MockMessage> msgs = new ArrayList<>();
        msgs.add(new MockMessage("https://t.me/proxy?server=a.test&port=443&secret=1111111111111111", null, null));
        msgs.add(new MockMessage("https://t.me/proxy?server=b.test&port=443&secret=2222222222222222", null, null));
        msgs.add(new MockMessage("https://t.me/proxy?server=c.test&port=443&secret=3333333333333333", null, null));

        List<ProxyScraper.ScrapedProxy> capped = ProxyScraper.extractProxiesFromMessages(msgs, 2);
        assertEquals(2, capped.size());
        assertEquals("a.test", capped.get(0).server);
        assertEquals("b.test", capped.get(1).server);
    }

    @Test
    public void parseProxyUrlPreservesBase64PlusAndDecodesPercentEscapes() {
        ProxyScraper.ScrapedProxy sp = ProxyScraper.parseProxyUrl(
                "https://t.me/proxy?server=host.example.com.&port=443&secret=eeAB+CD%2FEF%3D%3D");
        assertNotNull(sp);
        assertEquals("host.example.com", sp.server);
        assertEquals(443, sp.port);
        assertEquals("eeAB+CD/EF==", sp.secret);
        assertEquals(
                "https://t.me/proxy?server=host.example.com&port=443&secret=eeAB%2BCD%2FEF%3D%3D",
                sp.canonicalUrl);
    }

    @Test
    public void parseProxyUrlRejectsInvalidEntries() {
        assertNull(ProxyScraper.parseProxyUrl(null));
        assertNull(ProxyScraper.parseProxyUrl("https://t.me/proxy"));
        assertNull(ProxyScraper.parseProxyUrl("https://t.me/proxy?server=a.com&port=0&secret=1234567890"));
        assertNull(ProxyScraper.parseProxyUrl("https://t.me/proxy?server=a.com&port=70000&secret=1234567890"));
        assertNull(ProxyScraper.parseProxyUrl("https://t.me/proxy?server=a.com&port=abc&secret=1234567890"));
        assertNull(ProxyScraper.parseProxyUrl("https://t.me/proxy?server=a.com&port=443&secret=short"));
        assertNull(ProxyScraper.parseProxyUrl("https://t.me/proxy?server=...&port=443&secret=1234567890"));
        assertNull(ProxyScraper.parseProxyUrl("https://t.me/proxy?server=a.com&port=443"));
    }

    @Test
    public void percentDecodeHandlesMalformedSequencesSafely() {
        assertEquals("abc+def/ghi=", ProxyScraper.percentDecode("abc+def%2Fghi%3D"));
        assertEquals("100%ZZok", ProxyScraper.percentDecode("100%ZZok"));
        assertEquals("trail%", ProxyScraper.percentDecode("trail%"));
    }
}
