package dev.momentumdesk.news.source;

import dev.momentumdesk.news.FeedParser;
import dev.momentumdesk.news.TickerExtractor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Helpers for turning release pages into plain text and tickers. */
public final class Articles {
    public static final int MAX_BODY = 6000;
    private static final Pattern RELEASE_BODY = Pattern.compile(
            "(?is)<(section|div)[^>]*class=\"[^\"]*(?:release-body|release_body|article-body|articleBody|press-release-body|news-body|entry-content)[^\"]*\"[^>]*>(.*?)</\\1>");
    private static final Pattern PARAGRAPH = Pattern.compile("(?is)<p[^>]*>(.*?)</p>");
    private static final Pattern META_DESC = Pattern.compile(
            "(?is)<meta[^>]*(?:property|name)=\"(?:og:description|description)\"[^>]*content=\"([^\"]*)\"");
    private static final Pattern DATA_TICKER = Pattern.compile("data-ticker=[\"']([A-Z]{1,5}(?:\\.[A-Z])?)[\"']");

    private Articles() {}

    /** The release text of an HTML page, best effort, at most MAX_BODY characters. */
    public static String text(String html) {
        if (html == null) return null;
        String t = null;
        Matcher m = RELEASE_BODY.matcher(html);
        if (m.find()) t = FeedParser.stripHtml(m.group(2));
        if (t == null || t.length() < 200) {
            StringBuilder sb = new StringBuilder();
            Matcher p = PARAGRAPH.matcher(html);
            while (p.find() && sb.length() < MAX_BODY) {
                String para = FeedParser.stripHtml(p.group(1));
                if (para.length() > 40) sb.append(para).append('\n');
            }
            if (sb.length() > (t == null ? 0 : t.length())) t = sb.toString().trim();
        }
        if (t == null || t.isBlank()) {
            Matcher d = META_DESC.matcher(html);
            if (d.find()) t = FeedParser.decodeEntities(d.group(1));
        }
        return clip(t);
    }

    public static String clip(String t) {
        if (t == null) return null;
        t = t.strip();
        return t.length() > MAX_BODY ? t.substring(0, MAX_BODY) + "…" : t;
    }

    /** Tickers marked up with data-ticker="XYZ" (Benzinga) plus exchange-qualified ones in the text. */
    public static List<String> tickers(String html, String plainText) {
        Set<String> out = new LinkedHashSet<>();
        if (html != null) {
            Matcher m = DATA_TICKER.matcher(html);
            while (m.find()) out.add(m.group(1));
        }
        out.addAll(TickerExtractor.extract(plainText));
        return new ArrayList<>(out);
    }
}
