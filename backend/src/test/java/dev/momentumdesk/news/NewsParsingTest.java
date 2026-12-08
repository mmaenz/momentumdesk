package dev.momentumdesk.news;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NewsParsingTest {
    @Test
    void findsExchangeTickers() {
        assertEquals(List.of("ABCD"), TickerExtractor.extract("Acme Bio (NASDAQ: ABCD) Announces FDA Approval"));
        assertEquals(List.of("XYZ", "QQ"), TickerExtractor.extract("Foo (Nasdaq CM: XYZ) and Bar (NYSE American: QQ)"));
        assertEquals(List.of("BRK.B"), TickerExtractor.extract("(NYSE: BRK.B) reports"));
        assertEquals(List.of("OTCX"), TickerExtractor.extract("Company (OTCQB: OTCX) signs deal"));
        assertTrue(TickerExtractor.extract("NASDAQ rallied today").isEmpty());
    }

    @Test
    void parsesEdgarCik() {
        assertEquals(1234567L, TickerExtractor.edgarCik("8-K - Acme Corp (0001234567) (Filer)"));
        assertNull(TickerExtractor.edgarCik("no cik here"));
    }

    @Test
    void parsesRss() throws Exception {
        String xml = """
                <?xml version="1.0"?><rss version="2.0"><channel><title>x</title>
                <item><title>Acme (NASDAQ: ACME) wins contract</title><link>https://ex.com/a</link>
                <description>&lt;p&gt;Big &amp;amp; news&lt;/p&gt;</description><pubDate>Wed, 03 Dec 2025 13:30:00 GMT</pubDate></item>
                </channel></rss>""";
        var entries = FeedParser.parse(xml.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, entries.size());
        assertEquals("https://ex.com/a", entries.get(0).link());
        assertEquals(Instant.parse("2025-12-03T13:30:00Z"), entries.get(0).published());
        assertEquals("Big & news", FeedParser.stripHtml(entries.get(0).summary()));
    }

    @Test
    void parsesAtom() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="ISO-8859-1" ?><feed xmlns="http://www.w3.org/2005/Atom">
                <entry><title>8-K - Acme Corp (0001234567) (Filer)</title>
                <link rel="alternate" type="text/html" href="https://www.sec.gov/x.htm"/>
                <summary type="html">Item 8.01</summary><updated>2025-12-03T08:01:02-05:00</updated></entry></feed>""";
        var e = FeedParser.parse(xml.getBytes(StandardCharsets.ISO_8859_1)).get(0);
        assertEquals("https://www.sec.gov/x.htm", e.link());
        assertEquals(Instant.parse("2025-12-03T13:01:02Z"), e.published());
    }

    @Test
    void rejectsDoctype() {
        String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><rss><channel><item><title>&x;</title></item></channel></rss>";
        assertThrows(Exception.class, () -> FeedParser.parse(xml.getBytes(StandardCharsets.UTF_8)));
    }
}
