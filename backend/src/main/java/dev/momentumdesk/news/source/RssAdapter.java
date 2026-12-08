package dev.momentumdesk.news.source;

import dev.momentumdesk.news.FeedParser;
import dev.momentumdesk.news.TickerExtractor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Base for RSS/Atom press-release wires: tickers from "(NASDAQ: XYZ)" style mentions in title and description.
 * With {@link #enrichLimit()} &gt; 0, new items without a ticker in the feed are opened to read the full release,
 * which finds the ticker and gives the AI the complete text.
 */
public abstract class RssAdapter implements NewsAdapter {

    protected abstract List<String> feedUrls();

    protected Kind kind() {
        return Kind.PRESS_RELEASE;
    }

    /** Max. release pages opened per poll (0 = never). */
    protected int enrichLimit() {
        return 0;
    }

    /** Hook for feed-specific cleanup or ticker metadata. */
    protected Draft toDraft(FeedParser.Entry e) {
        String summary = FeedParser.stripHtml(e.summary());
        String title = FeedParser.decodeEntities(e.title()).strip();
        List<String> symbols = new ArrayList<>(Articles.tickers(e.summary(), title + " " + Objects.toString(summary, "")));
        return new Draft(title, e.link().strip(), summary, null, symbols,
                e.published() == null ? Instant.now() : e.published(), kind());
    }

    @Override
    public List<Draft> fetch(AdapterContext ctx) throws Exception {
        List<Draft> out = new ArrayList<>();
        Exception firstError = null;
        int ok = 0;
        for (String url : feedUrls()) {
            try {
                for (FeedParser.Entry e : FeedParser.parse(ctx.http().feed(url))) {
                    if (e.link() == null || e.link().isBlank() || e.title() == null || e.title().isBlank()) continue;
                    Draft d = toDraft(e);
                    if (d != null) out.add(d);
                }
                ok++;
            } catch (Exception e) {
                if (firstError == null) firstError = e;
            }
        }
        if (ok == 0 && firstError != null) throw firstError;
        return enrich(ctx, out);
    }

    private List<Draft> enrich(AdapterContext ctx, List<Draft> drafts) {
        int budget = enrichLimit();
        if (budget <= 0) return drafts;
        List<Draft> out = new ArrayList<>(drafts.size());
        for (Draft d : drafts) {
            if (budget > 0 && !ctx.known(d.url())) {
                budget--;
                try {
                    String html = ctx.http().page(d.url());
                    String body = Articles.text(html);
                    List<String> symbols = new ArrayList<>(d.symbols());
                    for (String s : TickerExtractor.extract(body)) if (!symbols.contains(s)) symbols.add(s);
                    out.add(new Draft(d.title(), d.url(), d.summary(), body, symbols, d.published(), d.kind()));
                    continue;
                } catch (Exception ignored) {
                    // keep the feed version
                }
            }
            out.add(d);
        }
        return out;
    }
}
