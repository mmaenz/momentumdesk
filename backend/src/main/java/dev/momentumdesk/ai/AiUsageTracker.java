package dev.momentumdesk.ai;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.http.HttpHeaders;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How much of each AI service's quota is used, from every source available:
 * <ul>
 *   <li>the user's own limit per day or month (ratings counted in the database),</li>
 *   <li>quota headers sent with every answer (Brave: monthly quota and what is left),</li>
 *   <li>a daily limit named in a quota error (Gemini free tier), counted against the ratings of the day,</li>
 *   <li>quota / credit errors (OpenAI insufficient_quota, Anthropic "credit balance too low", HTTP 402),</li>
 *   <li>with an admin key: the account's cost this month against a monthly budget, or xAI's prepaid credit (AiBilling).</li>
 * </ul>
 * From 80 % a service is HIGH (yellow) and gets a much smaller share of the items; at 100 % or after a quota error it is
 * EXHAUSTED (red) and left out until the quota resets (or, for credit, until it is checked again after 6 hours).
 */
@Singleton
public class AiUsageTracker {
    private static final Logger log = LoggerFactory.getLogger(AiUsageTracker.class);
    public static final double HIGH = 0.8;

    /** percent null = no limit known. level: OK, HIGH (≥ 80 %), EXHAUSTED; text explains the number. */
    @Serdeable
    /** ownLimit: the level comes from the limit the user set for this service, not from the provider. */
    public record Usage(@Nullable Integer percent, String level, @Nullable String text, @Nullable Instant until, boolean ownLimit) {
        public Usage(@Nullable Integer percent, String level, @Nullable String text, @Nullable Instant until) {
            this(percent, level, text, until, false);
        }

        static final Usage UNKNOWN = new Usage(null, "OK", null, null);

        public boolean exhausted() {
            return "EXHAUSTED".equals(level);
        }

        /** Share of the items in rotation: falls with usage, and much faster from 80 %. */
        public double weight() {
            if (exhausted()) return 0;
            if (percent == null) return 1;
            double u = percent / 100.0;
            double w = 1 - u;
            if (u >= HIGH) w *= 0.5;
            return Math.max(0.01, w);
        }
    }

    private final AiUsageRepository repo;
    private final NewsRatingRepository ratings;
    /** smooth weighted round robin state: per user, per service */
    private final Map<Long, Map<Long, Double>> current = new ConcurrentHashMap<>();

    public AiUsageTracker(AiUsageRepository repo, NewsRatingRepository ratings) {
        this.repo = repo;
        this.ratings = ratings;
    }

    static Instant startOfMonthUtc() {
        return LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    public Usage usage(AiConnection c) {
        Instant now = Instant.now();
        AiUsage u = repo.findById(c.id()).orElse(null);
        if (u != null && u.exhaustedUntil() != null && u.exhaustedUntil().isAfter(now)) {
            return new Usage(100, "EXHAUSTED", u.exhaustedReason(), u.exhaustedUntil());
        }
        double frac = -1;
        String text = null;
        boolean own = false;
        Instant until = null;
        long today = -1;
        if (c.dailyLimit() != null && c.dailyLimit() > 0) {
            long used = c.monthly() ? ratings.countByAiProviderIdAndCreatedAtGreaterThan(c.id(), startOfMonthUtc())
                    : (today = ratings.countByAiProviderIdAndCreatedAtGreaterThan(c.id(), AiRatingService.startOfDayUtc()));
            frac = used / (double) c.dailyLimit();
            own = true;
            text = String.format(Locale.ROOT, "%,d / %,d %s (your limit)", used, c.dailyLimit(), c.monthly() ? "this month" : "today");
            until = c.monthly() ? startOfMonthUtc().atZone(ZoneOffset.UTC).plusMonths(1).toInstant()
                    : AiRatingService.startOfDayUtc().plusSeconds(86_400);
        }
        if (u != null && u.learnedDailyLimit() != null && u.learnedDailyLimit() > 0) {
            if (today < 0) today = ratings.countByAiProviderIdAndCreatedAtGreaterThan(c.id(), AiRatingService.startOfDayUtc());
            double f = today / (double) u.learnedDailyLimit();
            if (f > frac) {
                frac = f;
                own = false;
                text = String.format(Locale.ROOT, "%,d / %,d today (free-tier limit reported by %s)", today, u.learnedDailyLimit(),
                        c.providerEnum().label);
                until = AiException.nextPacificMidnight();
            }
        }
        if (u != null && u.quotaLimit() != null && u.quotaLimit() > 0 && u.quotaResetAt() != null && u.quotaResetAt().isAfter(now)) {
            QuotaHeaders.Window w = new QuotaHeaders.Window(u.quotaLimit(), u.quotaRemaining() == null ? 0 : u.quotaRemaining(), 0,
                    u.quotaWindowS() == null ? 0 : u.quotaWindowS());
            if (w.used() > frac) {
                frac = w.used();
                own = false;
                text = String.format(Locale.ROOT, "%,d / %,d %s (reported by %s)", u.quotaLimit() - w.remaining(), u.quotaLimit(),
                        windowName(w.windowSeconds()), c.providerEnum().label);
                until = u.quotaResetAt();
            }
        }
        // cost read with the admin key (AiBilling): against the monthly budget, else (xAI) against spent + credit left
        if (u != null && u.costMonthCents() != null && c.adminKeyEnc() != null) {
            long spent = u.costMonthCents();
            double f = -1;
            String t = null;
            if (c.monthlyBudgetCents() != null && c.monthlyBudgetCents() > 0) {
                f = spent / (double) c.monthlyBudgetCents();
                t = AiBilling.usd(spent) + " of " + AiBilling.usd(c.monthlyBudgetCents()) + " budget this month";
            } else if (u.creditLeftCents() != null && spent + u.creditLeftCents() > 0) {
                f = spent / (double) (spent + u.creditLeftCents());
                t = AiBilling.usd(spent) + " spent this month, " + AiBilling.usd(u.creditLeftCents()) + " credit left";
            }
            if (f >= 0 && f > frac) {
                frac = f;
                own = false;
                text = t + " (" + c.providerEnum().label + " account)";
                until = startOfMonthUtc().atZone(ZoneOffset.UTC).plusMonths(1).toInstant();
            }
        }
        if (frac < 0) {
            if (u != null && u.creditLeftCents() != null && c.adminKeyEnc() != null) {
                return new Usage(null, "OK", AiBilling.usd(u.creditLeftCents()) + " credit left", null);
            }
            return Usage.UNKNOWN;
        }
        int pct = (int) Math.min(100, Math.floor(frac * 100));
        String level = frac >= 1 ? "EXHAUSTED" : frac >= HIGH ? "HIGH" : "OK";
        return new Usage(pct, level, text, until, own);
    }

    static String windowName(long seconds) {
        if (seconds >= 25 * 86_400) return "this month";
        if (seconds >= 6 * 86_400) return "this week";
        if (seconds >= 86_400) return "today";
        return "in " + Math.round(seconds / 3600.0) + " h";
    }

    /**
     * Order for the next item. Rotation: smooth weighted round robin, weights from {@link Usage#weight()}, so services
     * end up evenly used and one near its limit gets few items. Failover: list order, services at 80 % and more last.
     * Exhausted services are already filtered out by the caller.
     */
    public List<AiConnection> order(Long userId, boolean rotate, List<AiConnection> free) {
        if (free.size() < 2) return free;
        Map<Long, Usage> usage = new HashMap<>();
        for (AiConnection c : free) usage.put(c.id(), usage(c));
        if (!rotate) {
            List<AiConnection> out = new ArrayList<>(free);
            out.sort(Comparator.comparing(c -> "HIGH".equals(usage.get(c.id()).level()))); // stable: keeps list order
            return out;
        }
        Map<Long, Double> weights = new HashMap<>();
        for (AiConnection c : free) weights.put(c.id(), usage.get(c.id()).weight());
        return pick(free, weights, current.computeIfAbsent(userId, k -> new ConcurrentHashMap<>()));
    }

    /** Smooth weighted round robin (as in nginx): the chosen one first, the rest by weight as fallbacks. */
    static synchronized List<AiConnection> pick(List<AiConnection> free, Map<Long, Double> weights, Map<Long, Double> state) {
        double total = 0;
        AiConnection best = null;
        for (AiConnection c : free) {
            double w = weights.getOrDefault(c.id(), 1.0);
            total += w;
            double v = state.getOrDefault(c.id(), 0.0) + w;
            state.put(c.id(), v);
            if (best == null || v > state.get(best.id())) best = c;
        }
        state.put(best.id(), state.get(best.id()) - total);
        state.keySet().retainAll(free.stream().map(AiConnection::id).toList());
        List<AiConnection> out = new ArrayList<>();
        out.add(best);
        AiConnection first = best;
        free.stream().filter(c -> c != first).sorted(Comparator.comparingDouble(c -> -weights.getOrDefault(c.id(), 1.0)))
                .forEach(out::add);
        return out;
    }

    private AiUsage row(Long connectionId) {
        return repo.findById(connectionId).orElse(null);
    }

    private void store(AiUsage cur, AiUsage next) {
        if (cur == null) repo.save(next); else repo.update(next);
    }

    /** Quota headers of an answer (or error response). A window with nothing left marks the service as used up. */
    public void noteHeaders(AiConnection c, Optional<HttpHeaders> headers) {
        if (headers.isEmpty()) return;
        Optional<QuotaHeaders.Window> w = QuotaHeaders.parse(name -> headers.get().firstValue(name));
        if (w.isEmpty()) return;
        AiUsage cur = row(c.id());
        AiUsage next = (cur == null ? AiUsage.empty(c.id()) : cur).withQuota(w.get());
        if (w.get().remaining() <= 0) {
            next = next.withExhausted(next.quotaResetAt(), "quota of " + w.get().limit() + " " + windowName(w.get().windowSeconds())
                    + " used up", null);
        }
        store(cur, next);
    }

    /** A quota / credit error: leave the service out until it resets or is checked again. */
    public void exhausted(AiConnection c, AiException e) {
        Instant until = e.until != null ? e.until : Instant.now().plus(AiException.CREDIT_RECHECK);
        AiUsage cur = row(c.id());
        store(cur, (cur == null ? AiUsage.empty(c.id()) : cur).withExhausted(until, e.getMessage(), e.dailyLimit));
        log.info("AI service {} left out until {}: {}", c.id(), until, e.getMessage());
    }

    /** A successful test: the quota is evidently available again. */
    public void available(Long connectionId) {
        AiUsage cur = row(connectionId);
        if (cur != null && cur.exhaustedUntil() != null) store(cur, cur.withExhausted(null, null, null));
    }

    /** The service was changed (key, model, …): what was learned no longer applies. */
    public void forget(Long connectionId) {
        repo.deleteById(connectionId);
    }

    /** Every 10 minutes: services whose quota reset or whose credit is due for a check are tried again. */
    @Scheduled(initialDelay = "1m", fixedDelay = "10m")
    void refresh() {
        Instant now = Instant.now();
        for (AiUsage u : repo.findByExhaustedUntilLessThan(now)) repo.update(u.withExhausted(null, null, null));
        for (AiUsage u : repo.findByQuotaResetAtLessThan(now)) repo.update(u.withoutQuota());
    }
}
