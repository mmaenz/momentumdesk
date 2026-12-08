package dev.momentumdesk.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.organization.analytics.cost.BetaAnalyticsCostItem;
import com.anthropic.models.beta.organization.analytics.cost.CostListParams;
import dev.momentumdesk.common.Json;
import io.micronaut.context.annotation.Value;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

/**
 * Reads what an AI account spent this month (and for xAI the prepaid credit left) with the account's admin key: a normal
 * API key cannot read costs at any of these providers. Runs every 30 minutes for services that have an admin key.
 * <ul>
 *   <li>OpenAI: Costs API {@code GET /v1/organization/costs} (Admin key, organization owners only), daily buckets in USD.</li>
 *   <li>Anthropic: Usage and Cost Analytics API {@code GET /v1/organizations/analytics/cost} (Admin key {@code sk-ant-admin…}),
 *       amounts in USD cents. Data lands within about 4 hours (up to 24).</li>
 *   <li>xAI: Management API, prepaid balance and the invoice preview of the current billing period (management key + team ID).</li>
 * </ul>
 * The whole account is counted, not only what this app used.
 */
@Singleton
public class AiBilling {
    private static final Logger log = LoggerFactory.getLogger(AiBilling.class);

    record Cost(Long monthCents, Long creditLeftCents) {}

    private final AiConnectionRepository connections;
    private final AiUsageRepository usage;
    private final AiSettingsStore store;
    private final AiHttp http;
    private final String openAiBase;
    private final String anthropicBase;
    private final String xaiManagementBase;

    public AiBilling(AiConnectionRepository connections, AiUsageRepository usage, AiSettingsStore store, AiHttp http,
                     @Value("${app.ai.openai-base-url:}") String openAiBase,
                     @Value("${app.ai.anthropic-base-url:}") String anthropicBase,
                     @Value("${app.ai.xai-management-url:}") String xaiManagementBase) {
        this.connections = connections;
        this.usage = usage;
        this.store = store;
        this.http = http;
        this.openAiBase = openAiBase.isBlank() ? OpenAiRatingClient.OPENAI_URL : openAiBase.replaceAll("/+$", "");
        this.anthropicBase = anthropicBase;
        this.xaiManagementBase = xaiManagementBase.isBlank() ? "https://management-api.x.ai" : xaiManagementBase.replaceAll("/+$", "");
    }

    @Scheduled(initialDelay = "2m", fixedDelay = "30m")
    void refreshAll() {
        for (AiConnection c : connections.findAll()) {
            if (c.adminKeyEnc() != null && c.providerEnum().hasBillingApi()) check(c);
        }
    }

    /** Checks one service now and stores the result. Returns the error text, or null if it worked (or there is no admin key). */
    public String check(AiConnection c) {
        if (c.adminKeyEnc() == null || !c.providerEnum().hasBillingApi()) return null;
        AiUsage cur = usage.findById(c.id()).orElse(null);
        AiUsage base = cur == null ? AiUsage.empty(c.id()) : cur;
        String error = null;
        AiUsage next;
        try {
            Cost cost = fetch(c, store.adminKey(c));
            next = base.withCost(cost.monthCents(), cost.creditLeftCents(), null);
            if (cost.creditLeftCents() != null && cost.creditLeftCents() <= 0 && (base.exhaustedUntil() == null)) {
                // no prepaid credit: leave the service out until the next check finds some
                next = next.withExhausted(Instant.now().plus(Duration.ofMinutes(35)), c.providerEnum().label + ": no prepaid credit left", null);
            }
        } catch (AiException e) {
            error = e.getMessage();
            next = base.withCost(null, null, error);
            log.info("Cost check of AI service {} failed: {}", c.id(), error);
        } catch (RuntimeException e) {
            error = "cost check failed: " + e.getClass().getSimpleName();
            next = base.withCost(null, null, error);
            log.warn("Cost check of AI service {} failed", c.id(), e);
        }
        if (cur == null) usage.save(next); else usage.update(next);
        return error;
    }

    static Instant startOfMonthUtc() {
        return AiUsageTracker.startOfMonthUtc();
    }

    Cost fetch(AiConnection c, String adminKey) {
        return switch (c.providerEnum()) {
            case OPENAI -> new Cost(openAiMonth(adminKey), null);
            case ANTHROPIC -> new Cost(anthropicMonth(adminKey), null);
            case GROK -> xai(c, adminKey);
            default -> throw new AiException(AiException.Kind.CONFIG, c.providerEnum().label + " has no cost API");
        };
    }

    /** Sum of the daily cost buckets since the 1st of the month (USD → cents). */
    long openAiMonth(String adminKey) {
        long start = startOfMonthUtc().getEpochSecond();
        BigDecimal total = BigDecimal.ZERO;
        String page = null;
        for (int i = 0; i < 10; i++) {
            String url = openAiBase + "/organization/costs?start_time=" + start + "&bucket_width=1d&limit=31"
                    + (page == null ? "" : "&page=" + URLEncoder.encode(page, StandardCharsets.UTF_8));
            JsonNode res = http.get("OpenAI costs", url, Map.of("Authorization", "Bearer " + adminKey), 30);
            for (JsonNode bucket : Json.items(res, "data")) {
                for (JsonNode r : Json.items(bucket, "results")) {
                    JsonNode amount = Json.at(r, "amount");
                    double v = Json.dbl(amount, "value");
                    if (!Double.isNaN(v)) total = total.add(BigDecimal.valueOf(v));
                }
            }
            page = Json.text(res, "next_page");
            if (page == null || !Json.bool(res, "has_more")) break;
        }
        return total.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).longValue();
    }

    /** Cost since the 1st of the month: without a bucket width the API returns one row for the whole range (cents). */
    long anthropicMonth(String adminKey) {
        AnthropicOkHttpClient.Builder b = AnthropicOkHttpClient.builder().apiKey(adminKey).timeout(Duration.ofSeconds(30)).maxRetries(1);
        if (!anthropicBase.isBlank()) b.baseUrl(anthropicBase);
        AnthropicClient client = b.build();
        try {
            CostListParams params = CostListParams.builder()
                    .startingAt(startOfMonthUtc().atOffset(ZoneOffset.UTC))
                    .limit(1000L)
                    .build();
            BigDecimal cents = BigDecimal.ZERO;
            for (BetaAnalyticsCostItem item : client.beta().organization().analytics().cost().list(params).autoPager()) {
                cents = cents.add(new BigDecimal(item.cost().amount()));
            }
            return cents.setScale(0, RoundingMode.HALF_UP).longValue();
        } catch (AnthropicServiceException e) {
            throw AiException.forStatus(e.statusCode(), "Anthropic cost report", e.getMessage());
        } catch (AnthropicIoException e) {
            throw new AiException(AiException.Kind.UNAVAILABLE, "Anthropic cost report not reachable: " + e.getMessage());
        } finally {
            client.close();
        }
    }

    /**
     * xAI: the team ID comes from the service settings or from the management key itself. The balance's total is
     * negative while credit is left (purchases are negative, spending positive); the invoice preview gives the prepaid
     * credit used and the postpaid amount of the current billing period.
     */
    Cost xai(AiConnection c, String managementKey) {
        Map<String, String> auth = Map.of("Authorization", "Bearer " + managementKey);
        String team = c.billingAccount();
        if (team == null || team.isBlank()) {
            JsonNode me = http.get("xAI management", xaiManagementBase + "/auth/management-keys/validation", auth, 30);
            team = Json.text(me, "scopeId");
            if (team == null) team = Json.text(me, "teamId");
            if (team == null) throw new AiException(AiException.Kind.CONFIG, "xAI: enter the team ID (console.x.ai → Settings → Team)");
        }
        String t = URLEncoder.encode(team, StandardCharsets.UTF_8);
        JsonNode balance = http.get("xAI billing", xaiManagementBase + "/v1/billing/teams/" + t + "/prepaid/balance", auth, 30);
        Long total = cents(Json.at(balance, "total"), "val");
        Long creditLeft = total == null ? null : Math.max(0, -total);
        Long month = null;
        try {
            JsonNode preview = http.get("xAI billing", xaiManagementBase + "/v1/billing/teams/" + t + "/postpaid/invoice/preview", auth, 30);
            JsonNode inv = Json.at(preview, "coreInvoice");
            Long prepaidUsed = cents(Json.at(inv, "prepaidCreditsUsed"), "val");
            Long postpaid = cents(inv, "amountBeforeVat");
            if (prepaidUsed != null || postpaid != null) {
                month = Math.abs(prepaidUsed == null ? 0 : prepaidUsed) + Math.max(0, postpaid == null ? 0 : postpaid);
            }
        } catch (AiException e) {
            if (e.kind == AiException.Kind.AUTH) throw e;
            // the balance alone is enough
        }
        return new Cost(month, creditLeft);
    }

    private static Long cents(JsonNode n, String field) {
        String s = Json.text(n, field);
        if (s == null || s.isBlank()) return null;
        try {
            return new BigDecimal(s.strip()).setScale(0, RoundingMode.HALF_UP).longValue();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String usd(long cents) {
        return String.format(java.util.Locale.ROOT, "$%,.2f", cents / 100.0);
    }
}
