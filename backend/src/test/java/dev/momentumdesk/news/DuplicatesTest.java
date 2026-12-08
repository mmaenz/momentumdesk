package dev.momentumdesk.news;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DuplicatesTest {

    @Test
    void sameHeadlineDifferentSpelling() {
        assertEquals(Duplicates.key("BLAST RESOURCES HIGHLIGHTS PROJECTED GLOBAL URANIUM SUPPLY DEFICIT THROUGH 2045"),
                Duplicates.key("Blast Resources Highlights Projected Global Uranium Supply Deficit Through 2045"));
        assertEquals(Duplicates.key("Asylon Robotics Wins U.S. Air Force Contract to Bring Agility’s Humanoids"),
                Duplicates.key("Asylon Robotics Wins U.S. Air Force Contract to Bring Agility's Humanoids"));
    }

    @Test
    void cutOffHeadlineMatchesFullOne() {
        String full = Duplicates.key("Accuray Announces Moroccan Clinic as the First in the World to Treat Cancer Patients with the New System");
        String cut = Duplicates.key("Accuray Announces Moroccan Clinic as the First in the World to Treat…");
        assertTrue(Duplicates.sameTitle(full, cut));
        // a short common beginning is not enough
        assertFalse(Duplicates.sameTitle(Duplicates.key("Acme Corp Announces Results for the Third Quarter"),
                Duplicates.key("Acme Corp Announces Results for the Third Quarter of 2026 and Raises Guidance")));
    }

    @Test
    void genericOrConflictingIsNotADuplicate() {
        assertNull(Duplicates.key("Notice of Meeting"));
        assertTrue(Duplicates.compatibleSymbols(List.of("ABTS"), List.of()));
        assertTrue(Duplicates.compatibleSymbols(List.of("BDX"), List.of("BDX", "SERV")));
        assertFalse(Duplicates.compatibleSymbols(List.of("AAA"), List.of("BBB")));
        assertTrue(Duplicates.applies("PRESS_RELEASE") && Duplicates.applies("NEWS"));
        assertFalse(Duplicates.applies("FILING") || Duplicates.applies("HALT"));
    }

    private static final Instant T = Instant.parse("2026-12-07T14:00:00Z");

    private static boolean same(String title, List<String> s1, String src1, Duration gap, String title2, List<String> s2, String src2) {
        return Duplicates.sameStory(Duplicates.key(title), s1, src1, T, Duplicates.key(title2), s2, src2, T.plus(gap));
    }

    @Test
    void anotherSourceWithOtherTickersIsTheSameStory() {
        // real pairs from the database: the sources disagreed on the tickers, and the AI rated both copies
        assertTrue(same("AbraSilver Announces Board Change", List.of("ABRA"), "alpaca", Duration.ofMinutes(21),
                "AbraSilver Announces Board Change", List.of("ABBRF", "ELPW"), "stocktitan"));
        assertTrue(same("KBR Announces Closing of Trinzic’s Senior Notes Offering", List.of("KBR"), "stocktitan", Duration.ofMinutes(24),
                "KBR Announces Closing of Trinzic's Senior Notes Offering", List.of("TZIC"), "alpaca"));
    }

    @Test
    void sameSourceOrFarApartWithOtherTickersIsNot() {
        // one source, same headline, other tickers: another analyst action
        assertFalse(same("Morgan Stanley Adjusts Price Target on JPMorgan Chase", List.of("JPM"), "alpaca", Duration.ofHours(9),
                "Morgan Stanley Adjusts Price Target on JPMorgan Chase", List.of("MS"), "alpaca"));
        assertFalse(same("AbraSilver Announces Board Change", List.of("ABRA"), "alpaca", Duration.ofHours(30),
                "AbraSilver Announces Board Change", List.of("ABBRF"), "stocktitan"));
        // short headlines are too generic to ignore the tickers
        assertFalse(same("Acme Announces CFO Transition", List.of("ACME"), "alpaca", Duration.ZERO,
                "Acme Announces CFO Transition", List.of("ACMX"), "stocktitan"));
        // agreeing tickers: same story from any source (also the same source re-sending it)
        assertTrue(same("Acme Announces CFO Transition", List.of("ACME"), "alpaca", Duration.ofDays(2),
                "Acme Announces CFO Transition", List.of("ACME"), "alpaca"));
    }

    // ---- reworded copies (real pairs: a release, then Alpaca's version of it) ----

    static final Instant AT = Instant.parse("2026-12-08T13:00:00Z");

    static boolean rewrite(String release, String alpaca, String symbol, String company, int minutesLater) {
        return Duplicates.rewrite(
                new Duplicates.Headline(release, "PRESS_RELEASE", List.of(symbol), "stocktitan", AT),
                new Duplicates.Headline(alpaca, "NEWS", List.of(symbol), "alpaca", AT.plus(Duration.ofMinutes(minutesLater))),
                List.of(company));
    }

    @Test
    void newsServiceVersionOfAReleaseIsTheSameStory() {
        assertTrue(rewrite("Operational Execution and Debt Reduction Enable Holley to Amend Credit Agreement, Increasing Revolver to $125 Million, Extending Term to 2031 and Reducing Covenant Testing",
                "Holley Performance Brands Amends Senior Secured Credit Agreement", "HLLY", "Holley Inc.", 28));
        assertTrue(rewrite("Merlin Implements Plan to Sharpen Focus on Serving Its Customers and Advancing Merlin Pilot Features",
                "Merlin, Inc. Announces Strategic Restructuring Plan to Focus on Core Autonomous Flight Operations", "MRLN", "Merlin, Inc.", 9));
        assertTrue(rewrite("NETSOL Technologies' majority-owned subsidiary receives shareholder approval for share buyback program",
                "NetSol Technologies Subsidiary Receives Shareholder Approval for Buyback Program", "NTWK", "NetSol Technologies Inc.", 4));
        assertTrue(rewrite("BranchOut Food Secures 9,000-Store National Rollout for New Crunchy Cheese Sticks, With Estimated Annualized Revenue of $2.5 Million to $4 Million at Approximately 40% Gross Margin",
                "BranchOut Food Secures 9,000-Store National Rollout for Crunchy Cheese Sticks", "BOF", "BranchOut Food Inc.", 5));
        assertTrue(rewrite("Amaero Inc. Set To Join The Russell 3000® and Russell 2000® Indexes",
                "Amaero Inc. Named to Preliminary List for Russell U.S. Indexes Reconstitution", "AMRO", "Amaero Inc.", 30));
        assertTrue(rewrite("Stewards makes strategic decision to pass on PIXL acquisition",
                "Stewards, Inc. Cancels Proposed Acquisition of PIXL at Plantation", "SWRD", "Stewards, Inc.", 12));
    }

    @Test
    void otherNewsOfTheSameCompanyIsAnotherStory() {
        assertFalse(rewrite("BranchOut Food Secures 9,000-Store National Rollout for New Crunchy Cheese Sticks, With Estimated Annualized Revenue of $2.5 Million to $4 Million at Approximately 40% Gross Margin",
                "CEO Eric Healy Purchases 10,000 Shares of BranchOut Food Inc.", "BOF", "BranchOut Food Inc.", 5));
        assertFalse(rewrite("Starfighters Space to Deploy Its Most Powerful F-104 for Upcoming Missions Supporting Undisclosed Customer",
                "Starfighters Space Announces Executive Promotion and Personnel Additions", "FJET", "Starfighters Space, Inc.", 4));
        assertFalse(rewrite("AEVEX Awarded $24.7M U.S. Department of Homeland Security Contract for Chaser Unmanned Surface Vessel Operations",
                "BofA Securities Adjusts AEVEX Price Target to $19 From $17", "AVEX", "AEVEX Corp", 2));
        assertFalse(rewrite("GSI Technology Announces Initial GRINN Release, Expanding Developer Access to Gemini-II APU",
                "GSI Technology CFO Douglas M. Schirle Purchases 10,000 Shares", "GSIT", "GSI Technology Inc", 4));
        assertFalse(rewrite("Wabash Expands Dealer Network Serving California and Reno Through Trailer Solutions LLC Partnership",
                "Wabash Announces Continued Growth in 2027 Dry Van Backlog", "WNC", "Wabash National Corp", 3));
        // without a company name the first words of the headlines still stand for it
        assertFalse(rewrite("BranchOut Food Secures 9,000-Store National Rollout for New Crunchy Cheese Sticks",
                "CEO Eric Healy Purchases 10,000 Shares of BranchOut Food Inc.", "BOF", "", 5));
    }

    @Test
    void rewriteNeedsAnotherSourceATickerInCommonAndTime() {
        String release = "Operational Execution and Debt Reduction Enable Holley to Amend Credit Agreement";
        String alpaca = "Holley Performance Brands Amends Senior Secured Credit Agreement";
        assertFalse(rewrite(release, alpaca, "HLLY", "Holley Inc.", 180), "hours later");
        assertFalse(Duplicates.rewrite(new Duplicates.Headline(release, "NEWS", List.of("HLLY"), "alpaca", AT),
                new Duplicates.Headline(alpaca, "NEWS", List.of("HLLY"), "alpaca", AT), List.of()), "same source");
        assertFalse(Duplicates.rewrite(new Duplicates.Headline(release, "PRESS_RELEASE", List.of("HLLY"), "stocktitan", AT),
                new Duplicates.Headline(alpaca, "NEWS", List.of("XYZ"), "alpaca", AT), List.of()), "other ticker");
        assertFalse(Duplicates.rewrite(new Duplicates.Headline(release, "PRESS_RELEASE", List.of("HLLY"), "stocktitan", AT),
                new Duplicates.Headline(alpaca, "PRESS_RELEASE", List.of("HLLY"), "prnewswire", AT), List.of()),
                "two releases of a company are compared by headline only");
    }
}
