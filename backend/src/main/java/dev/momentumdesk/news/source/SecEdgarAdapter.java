package dev.momentumdesk.news.source;

import dev.momentumdesk.news.FeedParser;
import dev.momentumdesk.news.TickerExtractor;
import dev.momentumdesk.system.ApiKeyService;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SEC EDGAR "current events": 8-K / 6-K (material events) and 424B4 / 424B5 / S-1 (offerings, i.e. dilution).
 * The filer's CIK is mapped to its ticker with the SEC company directory.
 */
@Singleton
public class SecEdgarAdapter implements NewsAdapter {
    private static final String URL = "https://www.sec.gov/cgi-bin/browse-edgar?action=getcurrent&type=%s&company=&dateb=&owner=include&start=0&count=100&output=atom";
    private static final Map<String, String> FORMS = Map.of(
            "8-K", "material event",
            "6-K", "foreign issuer report",
            "424B4", "prospectus: priced offering",
            "424B5", "prospectus: shelf offering",
            "S-1", "registration of new shares");

    private final ApiKeyService keys;

    public SecEdgarAdapter(ApiKeyService keys) {
        this.keys = keys;
    }

    @Override
    public String id() {
        return "sec-edgar";
    }

    @Override
    public String name() {
        return "SEC EDGAR filings";
    }

    @Override
    public String description() {
        return "8-K, 6-K and offering filings (424B4, 424B5, S-1); ticker from the filer's CIK.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(60);
    }

    @Override
    public List<Draft> fetch(AdapterContext ctx) throws Exception {
        List<Draft> out = new ArrayList<>();
        Map<String, String> ua = Map.of("User-Agent", keys.secUserAgent());
        Exception first = null;
        for (var form : FORMS.entrySet()) {
            try {
                byte[] xml = ctx.http().feed(String.format(URL, form.getKey()), ua);
                for (FeedParser.Entry e : FeedParser.parse(xml)) {
                    if (e.link() == null || e.title() == null) continue;
                    Long cik = TickerExtractor.edgarCik(e.title());
                    List<String> symbols = cik == null ? List.of() : ctx.tickerForCik(cik).map(List::of).orElse(List.of());
                    String summary = FeedParser.stripHtml(e.summary());
                    String formType = e.title().contains(" - ") ? e.title().substring(0, e.title().indexOf(" - ")).strip() : form.getKey();
                    out.add(new Draft(FeedParser.decodeEntities(e.title()), e.link().strip(),
                            formType + " (" + form.getValue() + "). " + (summary == null ? "" : summary), null, symbols,
                            e.published() == null ? Instant.now() : e.published(), Kind.FILING));
                }
            } catch (Exception ex) {
                if (first == null) first = ex;
            }
        }
        if (out.isEmpty() && first != null) throw first;
        return out;
    }
}
