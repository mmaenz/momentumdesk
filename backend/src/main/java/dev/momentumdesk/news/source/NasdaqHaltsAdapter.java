package dev.momentumdesk.news.source;

import dev.momentumdesk.news.FeedParser;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Nasdaq Trader halt feed: all US-listed halts, including LULD volatility pauses on runners. */
@Singleton
public class NasdaqHaltsAdapter implements NewsAdapter {
    private static final DateTimeFormatter US_DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy");

    @Override
    public String id() {
        return "nasdaq-halts";
    }

    @Override
    public String name() {
        return "Nasdaq trading halts";
    }

    @Override
    public String description() {
        return "Halts and LULD pauses with reason and resumption time (nasdaqtrader.com).";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(30);
    }

    @Override
    public List<Draft> fetch(AdapterContext ctx) throws Exception {
        List<Draft> out = new ArrayList<>();
        for (FeedParser.Entry e : FeedParser.parse(ctx.http().feed("https://www.nasdaqtrader.com/rss.aspx?feed=tradehalts"))) {
            Draft d = toDraft(e);
            if (d != null) out.add(d);
        }
        return out;
    }

    static Draft toDraft(FeedParser.Entry e) {
        String symbol = e.field("IssueSymbol");
        String date = e.field("HaltDate");
        String time = e.field("HaltTime");
        if (symbol == null || symbol.isBlank() || date == null || date.isBlank() || time == null || time.isBlank()) return null;
        LocalDate d = LocalDate.parse(date.strip(), US_DATE);
        LocalTime t = LocalTime.parse(time.strip().length() > 8 ? time.strip().substring(0, 8) : time.strip());
        String reason = Halts.reason(e.field("ReasonCode"));
        String resume = e.field("ResumptionTradeTime");
        String summary = "Halted " + d + " " + t + " ET on " + nz(e.field("Market"), "?") + ". Reason: " + reason + "."
                + (resume == null || resume.isBlank() ? " Resumption: not yet announced." : " Trading resumes at " + resume.strip() + " ET.");
        String sym = symbol.strip().toUpperCase();
        return new Draft(Halts.title(sym, e.field("IssueName"), reason), Halts.url(sym, d, t), summary, null,
                List.of(sym), d.atTime(t).atZone(Halts.NY).toInstant(), Kind.HALT);
    }

    private static String nz(String s, String def) {
        return s == null || s.isBlank() ? def : s.strip();
    }
}
