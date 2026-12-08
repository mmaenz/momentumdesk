package dev.momentumdesk.news;

import dev.momentumdesk.news.source.NewsAdapter.Draft;
import dev.momentumdesk.news.source.NewsAdapter.Kind;
import dev.momentumdesk.news.source.TestAccess;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AdaptersTest {

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void nasdaqHaltFeedFieldsBecomeAHaltItem() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="utf-8"?>
                <rss version="2.0" xmlns:ndaq="http://www.nasdaqtrader.com/"><channel><title>halts</title>
                <item><title>ABCD</title><pubDate>Tue, 01 Dec 2026 15:04:11 GMT</pubDate>
                  <ndaq:HaltDate>12/01/2026</ndaq:HaltDate><ndaq:HaltTime>10:03:59.123</ndaq:HaltTime>
                  <ndaq:IssueSymbol>ABCD</ndaq:IssueSymbol><ndaq:IssueName>Abcd Therapeutics Inc</ndaq:IssueName>
                  <ndaq:Market>NASDAQ</ndaq:Market><ndaq:ReasonCode>LUDP</ndaq:ReasonCode>
                  <ndaq:ResumptionDate>12/01/2026</ndaq:ResumptionDate><ndaq:ResumptionTradeTime>10:08:59</ndaq:ResumptionTradeTime>
                </item></channel></rss>""";
        List<FeedParser.Entry> entries = FeedParser.parse(b(xml));
        assertEquals("ABCD", entries.get(0).field("IssueSymbol"));
        Draft d = TestAccess.nasdaqHalt(entries.get(0));
        assertEquals(Kind.HALT, d.kind());
        assertEquals(List.of("ABCD"), d.symbols());
        assertTrue(d.title().contains("volatility trading pause (LULD)"), d.title());
        assertTrue(d.summary().contains("resumes at 10:08:59"), d.summary());
        assertEquals("2026-12-01T15:03:59Z", d.published().toString());
        // NYSE lists the same halt: same URL, so it is stored once
        List<Draft> nyse = TestAccess.nyseHalts("""
                Halt Date,Halt Time,Symbol,Name,Exchange,Reason,Resume Date,NYSE Resume Time
                2026-12-01,10:03:59,ABCD,"Abcd Therapeutics, Inc",NASDAQ,LULD pause,2026-12-01,10:08:59
                """);
        assertEquals(1, nyse.size());
        assertEquals(d.url(), nyse.get(0).url());
        assertEquals("ABCD", nyse.get(0).symbols().get(0));
    }

    @Test
    void stockTitanTickerComesFromTheLink() throws Exception {
        String xml = """
                <rss version="2.0"><channel><item>
                  <title>Korn Ferry Reports Q2 Results | KFY Stock News</title>
                  <link>https://www.stocktitan.net/news/KFY/korn-ferry-reports-q2-results-abc.html</link>
                  <description>&lt;p&gt;Revenue up 9%&lt;/p&gt;</description>
                  <pubDate>Wed, 02 Dec 2026 12:00:00 +0000</pubDate></item></channel></rss>""";
        Draft d = TestAccess.stockTitan(FeedParser.parse(b(xml)).get(0));
        assertEquals("Korn Ferry Reports Q2 Results", d.title());
        assertEquals(List.of("KFY"), d.symbols());
        assertEquals("Revenue up 9%", d.summary());
    }

    @Test
    void benzingaDataTickerAndWireMentions() throws Exception {
        String xml = """
                <rss version="2.0"><channel><item>
                  <title>Why Shares Are Trading Higher &#8217;Today&#8217;</title><link>https://www.benzinga.com/x/1</link>
                  <description><![CDATA[<p>Shares of <a data-ticker="NVDA" href="#">Nvidia</a> and Acme (NASDAQ: ACME) rose.</p>]]></description>
                </item></channel></rss>""";
        Draft d = TestAccess.rss(FeedParser.parse(b(xml)).get(0));
        assertEquals(List.of("NVDA", "ACME"), d.symbols());
        assertEquals("Why Shares Are Trading Higher ’Today’", d.title());
    }

    @Test
    void yahooOnlyTagsItemsThatMentionTheSymbol() {
        assertTrue(TestAccess.mentions("Why AI Stock $SOUN jumps", "SOUN"));
        assertTrue(TestAccess.mentions("SoundHound (SOUN) rallies", "SOUN"));
        assertFalse(TestAccess.mentions("Stocks said to rally on Fed hopes", "AI"));
        assertFalse(TestAccess.mentions("ARKAI fund flows", "AI"));
    }

    @Test
    void entitiesAndScriptsAreRemoved() {
        assertEquals("A – B’s \"c\" ©", FeedParser.stripHtml("A &ndash; B&#8217;s &quot;c&quot; &#xA9;<script>x()</script>"));
    }
}
