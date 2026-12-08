package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class FilingRulesTest {
    static NewsItem filing(String title, String summary) {
        return new NewsItem(1L, "SEC EDGAR", "sec-edgar", "FILING", title, "https://www.sec.gov/x", summary, null,
                ",ACME,", Instant.now(), null);
    }

    static final String HEAD = "8-K (material event). Filed: 2026-12-08 AccNo: 0001140361-26-047368 Size: 529 KB ";

    @Test
    void dilutionAndDelistingAreRatedByRule() {
        var d = FilingRules.fixed(filing("8-K - ACME THERAPEUTICS INC (0001133416) (Filer)",
                HEAD + "Item 1.01: Entry into a Material Definitive Agreement Item 3.02: Unregistered Sales of Equity Securities Item 9.01: Financial Statements and Exhibits")).orElseThrow();
        assertEquals(2, d.score());
        assertEquals("OFFERING_DILUTION", d.catalyst());
        assertEquals("SEC 8-K Item 3.02", d.model());
        assertTrue(d.summary().startsWith("ACME THERAPEUTICS INC reports unregistered sale of shares"), d.summary());

        var l = FilingRules.fixed(filing("8-K - Tiny Corp (0000999999) (Filer)",
                HEAD + "Item 3.01: Notice of Delisting or Failure to Satisfy a Continued Listing Rule or Standard")).orElseThrow();
        assertEquals("DELISTING", l.catalyst());
        assertEquals("SEC 8-K Item 3.01", l.model());

        var both = FilingRules.fixed(filing("8-K - Tiny Corp (0000999999) (Filer)",
                HEAD + "Item 3.01: Notice of Delisting Item 3.02: Unregistered Sales of Equity Securities")).orElseThrow();
        assertEquals("SEC 8-K Item 3.01 + 3.02", both.model());
        assertTrue(both.summary().length() <= RatingPrompt.MAX_SUMMARY);
    }

    @Test
    void otherFilingsGoToTheAi() {
        assertTrue(FilingRules.fixed(filing("8-K - Holley Inc. (0001822928) (Filer)",
                HEAD + "Item 1.01: Entry into a Material Definitive Agreement Item 2.03: Creation of a Direct Financial Obligation")).isEmpty());
        assertTrue(FilingRules.fixed(filing("6-K - Foreign Co (0001986247) (Filer)", HEAD + "Item 3.02: x")).isEmpty(), "not an 8-K");
        assertTrue(FilingRules.fixed(filing("8-K - X (0001) (Filer)", null)).isEmpty());
    }

    /** The SQL regex (PostgreSQL ~) behaves like Java's here: same syntax subset. */
    @Test
    void ratedItemsSelectTheRelevantFilings() {
        Pattern p = Pattern.compile(FilingRules.RATED_ITEMS);
        for (String yes : new String[]{"Item 1.01: Entry", "Item 2.02: Results", "Item 3.02: Unregistered", "Item 4.02: Non-Reliance", "Item 5.01: Changes in Control", "Item 2.06: Material Impairments"})
            assertTrue(p.matcher(HEAD + yes).find(), yes);
        for (String no : new String[]{"Item 5.02: Departure of Directors", "Item 5.07: Submission of Matters to a Vote", "Item 7.01: Regulation FD Disclosure Item 9.01: Financial Statements", "Item 8.01: Other Events", "Item 4.01: Changes in Registrant's Certifying Accountant", "Item 5.03: Amendments to Articles"})
            assertFalse(p.matcher(HEAD + no).find(), no);
    }
}
