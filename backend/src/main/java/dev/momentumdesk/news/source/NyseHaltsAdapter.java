package dev.momentumdesk.news.source;

import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** NYSE's current-halts CSV (also lists halts on other venues); deduplicates with the Nasdaq feed. */
@Singleton
public class NyseHaltsAdapter implements NewsAdapter {
    @Override
    public String id() {
        return "nyse-halts";
    }

    @Override
    public String name() {
        return "NYSE trading halts";
    }

    @Override
    public String description() {
        return "Current halts published by NYSE (CSV), including resumption times.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(45);
    }

    @Override
    public List<Draft> fetch(AdapterContext ctx) throws Exception {
        return parse(ctx.http().text("https://www.nyse.com/api/trade-halts/current/download", Map.of()));
    }

    /** Columns: Halt Date, Halt Time, Symbol, Name, Exchange, Reason, Resume Date, NYSE Resume Time */
    static List<Draft> parse(String csv) {
        List<Draft> out = new ArrayList<>();
        String[] lines = csv.split("\r?\n");
        for (int i = 1; i < lines.length; i++) {
            List<String> c = splitCsv(lines[i]);
            if (c.size() < 6 || c.get(0).isBlank() || c.get(2).isBlank()) continue;
            try {
                LocalDate d = LocalDate.parse(c.get(0).strip());
                LocalTime t = LocalTime.parse(c.get(1).strip());
                String sym = c.get(2).strip().toUpperCase();
                String name = c.get(3).replace("\"", "").strip();
                String reason = c.get(5).isBlank() ? "halt" : c.get(5).strip();
                String resume = c.size() > 7 ? c.get(7).strip() : "";
                String summary = "Halted " + d + " " + t + " ET on " + c.get(4).strip() + ". Reason: " + reason + "."
                        + (resume.isEmpty() ? " Resumption: not yet announced." : " Trading resumes at " + resume + " ET.");
                out.add(new Draft(Halts.title(sym, name, reason), Halts.url(sym, d, t), summary, null, List.of(sym),
                        d.atTime(t).atZone(Halts.NY).toInstant(), Kind.HALT));
            } catch (Exception ignored) {
                // malformed line
            }
        }
        return out;
    }

    static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (ch == ',' && !quoted) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out;
    }
}
