package dev.momentumdesk.ai;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Keyword catalyst detection for providers that only return sentiment (Amazon Comprehend). Checked in order, the
 * first match wins; dilution and listing problems come first because they matter most for small caps.
 */
public final class CatalystKeywords {
    private static final Map<String, Pattern> RULES = new LinkedHashMap<>();

    static {
        rule("OFFERING_DILUTION", "registered direct|public offering|private placement|at[- ]the[- ]market|\\bATM\\b|"
                + "pricing of .{0,40}offering|offering of .{0,40}(shares|units|warrants)|convertible (note|debenture)s?|"
                + "warrant (exercise|inducement)|shelf registration|equity line|424B[45]|\\bS-1\\b|\\bS-3\\b");
        rule("REVERSE_SPLIT", "reverse (stock )?split|share consolidation");
        rule("DELISTING", "delist|deficiency notice|minimum bid price|non-?compliance with .{0,30}listing|going concern|"
                + "chapter 11|bankruptcy");
        rule("FDA", "\\bFDA\\b|food and drug administration|\\bPDUFA\\b|breakthrough therapy|fast track designation|"
                + "orphan drug|\\b510\\(k\\)|\\bNDA\\b|\\bBLA\\b|\\bEUA\\b");
        rule("CLINICAL_TRIAL", "phase (1|2|3|i{1,3})\\b|clinical trial|topline (data|results)|primary endpoint|"
                + "patient dosed|enrollment");
        rule("MERGER_ACQUISITION", "merger|acqui(re|res|red|sition)|definitive agreement to|tender offer|takeover|"
                + "business combination|buyout");
        rule("EARNINGS", "(first|second|third|fourth|q[1-4]|full[- ]year|quarter(ly)?) .{0,30}(results|earnings)|"
                + "\\bEPS\\b|net (income|loss) of|revenue (of|grew|increased|decreased)");
        rule("GUIDANCE", "guidance|outlook|raises .{0,20}forecast|expects revenue");
        rule("CONTRACT", "contract|purchase order|awarded|\\bwins?\\b .{0,30}(deal|order|tender)|supply agreement");
        rule("PARTNERSHIP", "partner(ship|s with)|collaborat|joint venture|strategic alliance|license agreement|"
                + "memorandum of understanding|\\bMOU\\b");
        rule("BUYBACK_DIVIDEND", "buyback|repurchase|dividend");
        rule("ANALYST", "price target|upgrade[sd]?|downgrade[sd]?|initiates coverage|analyst");
        rule("LEGAL_REGULATORY", "lawsuit|class action|settlement|investigation|subpoena|\\bSEC\\b charges|patent");
        rule("MANAGEMENT", "appoints|appointment of|chief executive|\\bCEO\\b|\\bCFO\\b|board of directors|resign");
        rule("CRYPTO_AI_THEME", "bitcoin|crypto|blockchain|treasury reserve|artificial intelligence|\\bAI\\b|"
                + "quantum");
        rule("PRODUCT", "launch(es|ed)?|unveil|introduc(es|ed)|new product|commercial availability");
        rule("FILING", "\\b(8-K|6-K|10-Q|10-K)\\b");
    }

    private CatalystKeywords() {}

    private static void rule(String catalyst, String regex) {
        RULES.put(catalyst, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }

    public static String detect(String text) {
        if (text == null) return "OTHER";
        for (var e : RULES.entrySet()) if (e.getValue().matcher(text).find()) return e.getKey();
        return "OTHER";
    }

    /** Catalysts that are bad for a small cap however positively the release is worded. */
    public static boolean usuallyNegative(String catalyst) {
        return "OFFERING_DILUTION".equals(catalyst) || "REVERSE_SPLIT".equals(catalyst) || "DELISTING".equals(catalyst);
    }
}
