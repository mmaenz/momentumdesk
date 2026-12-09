package dev.momentumdesk.ai;

/**
 * A provider call failed. permanent: retrying the same item will not help (bad answer, refusal);
 * otherwise the provider or configuration is at fault (key, quota, network) and the user's queue backs off.
 */
public class AiException extends RuntimeException {
    /** QUOTA: free credit / quota used up; the service is left out until {@link #until}. */
    /** OVERLOADED: the service is busy for the moment (HTTP 503 "high demand", Anthropic 529): retry shortly */
    public enum Kind { AUTH, RATE_LIMIT, UNAVAILABLE, OVERLOADED, BAD_ANSWER, REFUSED, CONFIG, QUOTA }

    public final Kind kind;
    /** QUOTA: when to try again (null = in {@link #CREDIT_RECHECK}) */
    public java.time.Instant until;
    /** QUOTA: a daily limit the provider named in its error (Gemini free tier) */
    public Integer dailyLimit;

    /** Credit used up: checked again after this (the user may have topped up). */
    public static final java.time.Duration CREDIT_RECHECK = java.time.Duration.ofHours(6);
    private static final java.util.regex.Pattern QUOTA_VALUE = java.util.regex.Pattern.compile("\"quotaValue\"\\s*:\\s*\"?(\\d+)");

    public static AiException quota(String message, java.time.Instant until, Integer dailyLimit) {
        AiException e = new AiException(Kind.QUOTA, message);
        e.until = until;
        e.dailyLimit = dailyLimit;
        return e;
    }

    /** Google's free-tier daily quotas reset at midnight Pacific time. */
    public static java.time.Instant nextPacificMidnight() {
        java.time.ZoneId la = java.time.ZoneId.of("America/Los_Angeles");
        return java.time.LocalDate.now(la).plusDays(1).atStartOfDay(la).toInstant();
    }

    public AiException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public AiException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public boolean itemSpecific() {
        return kind == Kind.BAD_ANSWER || kind == Kind.REFUSED;
    }

    static java.time.Instant startOfNextMonthUtc() {
        return java.time.LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1).plusMonths(1).atStartOfDay()
                .toInstant(java.time.ZoneOffset.UTC);
    }

    static java.time.Instant startOfNextDayUtc() {
        return java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
    }

    public static AiException forStatus(int status, String provider, String body) {
        String detail = body == null ? "" : body.replaceAll("\\s+", " ").strip();
        if (detail.length() > 200) detail = detail.substring(0, 200) + "…";
        String msg = provider + " answered HTTP " + status + (detail.isEmpty() ? "" : ": " + detail);
        String b = body == null ? "" : body;
        if (status == 402) return quota(provider + ": out of credit (HTTP 402)", null, null);
        if (b.contains("insufficient_quota")) return quota(provider + ": quota / credit used up (insufficient_quota)", null, null);
        String lower = b.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("credit balance is too low")) return quota(provider + ": credit balance too low", null, null);
        // Hugging Face (monthly included credits), xAI (team without credits), Alibaba (free quota used up with
        // "free quota only" on, or account in arrears)
        if (lower.contains("exceeded your monthly included credits")) {
            return quota(provider + ": monthly included credits used up", startOfNextMonthUtc(), null);
        }
        if (b.contains("FreeTierOnly") || lower.contains("free tier of the model has been exhausted")) {
            return quota(provider + ": free quota of this model used up", null, null);
        }
        if (b.contains("Arrearage")) return quota(provider + ": account in arrears (no credit)", null, null);
        if ((status == 403 || status == 429) && (lower.contains("doesn't have any credits") || lower.contains("does not have any credits")
                || lower.contains("ran out of credits") || lower.contains("out of credits") || lower.contains("spending limit"))) {
            return quota(provider + ": no credits left", null, null);
        }
        // OpenRouter: free models allow a number of requests per day (more after buying credit), reset at 00:00 UTC
        if (status == 429 && lower.contains("free-models-per-day")) {
            return quota(provider + ": daily limit of free-model requests used up", startOfNextDayUtc(), null);
        }
        if (status == 429 && b.contains("PerDay")) {
            java.util.regex.Matcher m = QUOTA_VALUE.matcher(b);
            Integer limit = m.find() ? Integer.valueOf(m.group(1)) : null;
            String what = limit == null ? "daily quota used up" : limit == 0 ? "no free-tier quota for this model" : "daily quota of " + limit + " requests used up";
            return quota(provider + ": " + what, nextPacificMidnight(), limit);
        }
        if (status == 401 || status == 403) return new AiException(Kind.AUTH, provider + " rejected the API key (HTTP " + status + ")");
        if (status == 429) return new AiException(Kind.RATE_LIMIT, provider + " rate limit or quota reached (HTTP 429)");
        if (status == 400 || status == 404 || status == 422) return new AiException(Kind.CONFIG, msg);
        // Gemini's free tier gets "This model is currently experiencing high demand" often, between normal answers
        if (status == 503 || status == 529) return new AiException(Kind.OVERLOADED, msg);
        return new AiException(Kind.UNAVAILABLE, msg);
    }
}
