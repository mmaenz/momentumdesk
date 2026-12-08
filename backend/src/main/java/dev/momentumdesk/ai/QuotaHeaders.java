package dev.momentumdesk.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Quota from IETF-style rate-limit headers with one value per window, as sent by Brave:
 * X-RateLimit-Policy: 1;w=1, 15000;w=2592000 · X-RateLimit-Limit: 1, 15000 · X-RateLimit-Remaining: 1, 14000 ·
 * X-RateLimit-Reset: 1, 1419704 (seconds). Only the longest window (at least an hour) matters for usage; per-second
 * limits are handled by pausing on HTTP 429. A window with limit 0 is no quota at all: Brave reports "0 of 0" for its
 * monthly window on plans without a request quota (credits) while answering normally; running out of credit comes
 * as an error answer instead.
 */
public final class QuotaHeaders {
    public record Window(int limit, int remaining, long resetSeconds, long windowSeconds) {
        public double used() {
            return limit <= 0 ? 0 : Math.min(1, Math.max(0, (limit - remaining) / (double) limit));
        }
    }

    private QuotaHeaders() {}

    public static Optional<Window> parse(Function<String, Optional<String>> header) {
        List<Long> limit = numbers(header.apply("x-ratelimit-limit"));
        List<Long> remaining = numbers(header.apply("x-ratelimit-remaining"));
        List<Long> reset = numbers(header.apply("x-ratelimit-reset"));
        List<Long> windows = header.apply("x-ratelimit-policy").map(QuotaHeaders::windows).orElse(List.of());
        int n = Math.min(limit.size(), Math.min(remaining.size(), reset.size()));
        if (n == 0) return Optional.empty();
        int best = -1;
        long bestWindow = -1;
        for (int i = 0; i < n; i++) {
            if (limit.get(i) <= 0) continue;
            // without a policy header the window length is unknown: use the time to reset as a lower bound
            long w = i < windows.size() ? windows.get(i) : reset.get(i);
            if (w > bestWindow) {
                bestWindow = w;
                best = i;
            }
        }
        if (bestWindow < 3600) return Optional.empty();
        return Optional.of(new Window((int) Math.min(Integer.MAX_VALUE, limit.get(best)),
                (int) Math.min(Integer.MAX_VALUE, remaining.get(best)), reset.get(best), bestWindow));
    }

    private static List<Long> numbers(Optional<String> v) {
        List<Long> out = new ArrayList<>();
        if (v.isEmpty()) return out;
        for (String p : v.get().split(",")) {
            try {
                out.add(Long.parseLong(p.strip().split(";")[0].strip()));
            } catch (NumberFormatException e) {
                return List.of();
            }
        }
        return out;
    }

    /** "1;w=1, 15000;w=2592000" → [1, 2592000] */
    private static List<Long> windows(String policy) {
        List<Long> out = new ArrayList<>();
        for (String p : policy.split(",")) {
            long w = -1;
            for (String part : p.split(";")) {
                String t = part.strip();
                if (t.startsWith("w=")) {
                    try {
                        w = Long.parseLong(t.substring(2).strip());
                    } catch (NumberFormatException ignored) {
                        // keep -1
                    }
                }
            }
            out.add(w);
        }
        return out;
    }
}
