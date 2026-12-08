package dev.momentumdesk.ai;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

/**
 * AI news rating: general settings (/settings) and the user's AI services (/connections), used in turn.
 */
@Controller("/api/ai")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AiController {

    @Serdeable
    public record ProviderInfo(String id, String label, String defaultModel, boolean needsKey, boolean usesBaseUrl,
                               boolean usesAwsCredentials, List<String> models, String defaultBaseUrl, List<String> regions,
                               boolean costApi) {}

    /** Cost read with the admin key (USD): this month, prepaid credit left (xAI), when, and the last error. */
    @Serdeable
    public record CostView(@Nullable Double monthUsd, @Nullable Double creditLeftUsd, @Nullable Instant checkedAt,
                           @Nullable String error) {}

    @Serdeable
    public record ConnectionView(Long id, String provider, String label, @Nullable String model, String effectiveModel,
                                 boolean keyConfigured, @Nullable String keyHint, @Nullable String baseUrl,
                                 @Nullable String keyId, @Nullable String region, boolean enabled, int position,
                                 @Nullable Integer dailyLimit, String limitPeriod, long usedToday,
                                 AiUsageTracker.Usage usage, @Nullable Instant pausedUntil,
                                 @Nullable String lastError, @Nullable Instant lastErrorAt,
                                 boolean adminKeyConfigured, @Nullable String adminKeyHint, @Nullable Double monthlyBudget,
                                 @Nullable String billingAccount, @Nullable CostView cost, boolean shared) {}

    /** A service another user shares: who, which AI, and whether it is usable right now (null status = yes). */
    @Serdeable
    public record SharedAiView(String owner, String label, @Nullable String status) {}

    /** rotation: instance setting (admin, see AiRotation); sharedByOthers: services other users share with everyone. */
    @Serdeable
    public record SettingsView(boolean autoRate, String scope, int dailyLimit, String rotation, long usedToday,
                               @Nullable String lastError, @Nullable Instant lastErrorAt,
                               List<ConnectionView> connections, List<SharedAiView> sharedByOthers,
                               List<ProviderInfo> providers) {}

    private final AiSettingsStore store;
    private final AiRatingService service;
    private final NewsRatingRepository ratings;
    private final AiRotation rotation;
    private final dev.momentumdesk.auth.UserRepository users;

    private final AiBilling billing;
    private final AiUsageRepository usageRepo;

    public AiController(AiSettingsStore store, AiRatingService service, NewsRatingRepository ratings, AiRotation rotation,
                        AiBilling billing, AiUsageRepository usageRepo, dev.momentumdesk.auth.UserRepository users) {
        this.users = users;
        this.billing = billing;
        this.usageRepo = usageRepo;
        this.rotation = rotation;
        this.store = store;
        this.service = service;
        this.ratings = ratings;
    }

    private ConnectionView view(AiConnection c) {
        return new ConnectionView(c.id(), c.provider(), c.providerEnum().label, c.model(), c.effectiveModel(),
                c.apiKeyEnc() != null, c.apiKeyHint(), c.baseUrl(), c.keyId(), c.region(), c.enabled(), c.position(),
                c.dailyLimit(), c.limitPeriod(), service.usedToday(c), service.usage(c), service.pausedUntil(c), c.lastError(), c.lastErrorAt(),
                c.adminKeyEnc() != null, c.adminKeyHint(), c.monthlyBudgetCents() == null ? null : c.monthlyBudgetCents() / 100.0,
                c.billingAccount(), costView(c), c.shared());
    }

    private CostView costView(AiConnection c) {
        if (c.adminKeyEnc() == null) return null;
        AiUsage u = usageRepo.findById(c.id()).orElse(null);
        if (u == null || u.costCheckedAt() == null) return new CostView(null, null, null, null);
        return new CostView(u.costMonthCents() == null ? null : u.costMonthCents() / 100.0,
                u.creditLeftCents() == null ? null : u.creditLeftCents() / 100.0, u.costCheckedAt(), u.costError());
    }

    /** After a save with an admin key: read the costs right away (the error shows in the cost line). */
    private void checkCosts(AiConnection c) {
        if (c != null && c.adminKeyEnc() != null) billing.check(c);
    }

    private SettingsView view(Long userId) {
        UserAiSettings s = store.get(userId);
        List<ProviderInfo> providers = Arrays.stream(AiProvider.values()).filter(p -> p != AiProvider.NONE)
                .map(p -> new ProviderInfo(p.name(), p.label, p.defaultModel, p.needsKey, p.usesBaseUrl, p.usesAwsCredentials(),
                        p.models, p.usesBaseUrl ? AiProvider.DEFAULT_LOCAL_URL : null,
                        p.usesAwsCredentials() ? AiProvider.AWS_REGIONS : List.of(), p.hasBillingApi()))
                .toList();
        java.util.Map<Long, String> names = new java.util.HashMap<>();
        List<SharedAiView> others = store.shared().stream().filter(c -> !c.userId().equals(userId))
                .map(c -> new SharedAiView(names.computeIfAbsent(c.userId(),
                        id -> users.findById(id).map(dev.momentumdesk.auth.User::displayName).orElse("user " + id)),
                        c.label(), service.unavailableReason(c)))
                .toList();
        return new SettingsView(s.autoRate(), s.scope(), s.dailyLimit(), rotation.mode(), service.usedToday(userId),
                s.lastError(), s.lastErrorAt(), store.connections(userId).stream().map(this::view).toList(), others, providers);
    }

    private static <T> T badRequestOn(Supplier<T> action) {
        try {
            return action.get();
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (NoSuchElementException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @Get("/settings")
    public SettingsView settings(Authentication auth) {
        return view(CurrentUser.id(auth));
    }

    @Put("/settings")
    public SettingsView update(Authentication auth, @Body AiSettingsStore.SettingsUpdate body) {
        Long uid = CurrentUser.id(auth);
        badRequestOn(() -> store.saveSettings(uid, body));
        return view(uid);
    }

    /** A local AI URL makes the server connect wherever it points, so only administrators may set one. */
    private static void checkLocal(Authentication auth, AiSettingsStore.ConnectionUpdate body) {
        if ("LOCAL".equalsIgnoreCase(body.provider()) && !auth.getRoles().contains("ADMIN")) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only an administrator can configure a local AI server.");
        }
    }

    @Post("/connections")
    public SettingsView add(Authentication auth, @Body AiSettingsStore.ConnectionUpdate body) {
        checkLocal(auth, body);
        Long uid = CurrentUser.id(auth);
        AiConnection c = badRequestOn(() -> store.saveConnection(uid, null, body));
        checkCosts(c);
        return view(uid);
    }

    @Put("/connections/{id}")
    public SettingsView change(Authentication auth, @PathVariable Long id, @Body AiSettingsStore.ConnectionUpdate body) {
        checkLocal(auth, body);
        Long uid = CurrentUser.id(auth);
        AiConnection c = badRequestOn(() -> store.saveConnection(uid, id, body));
        service.reset(c.id());
        checkCosts(c);
        return view(uid);
    }

    /** Read the account's costs now (admin key needed). */
    @Post("/connections/{id}/costs")
    public SettingsView costs(Authentication auth, @PathVariable Long id) {
        Long uid = CurrentUser.id(auth);
        AiConnection c = badRequestOn(() -> store.connection(uid, id));
        if (c.adminKeyEnc() == null) throw new ApiException(HttpStatus.BAD_REQUEST, "no admin key stored for this service");
        billing.check(c);
        return view(uid);
    }

    @Delete("/connections/{id}")
    public SettingsView remove(Authentication auth, @PathVariable Long id) {
        Long uid = CurrentUser.id(auth);
        badRequestOn(() -> {
            store.deleteConnection(uid, id);
            return null;
        });
        service.reset(id);
        return view(uid);
    }

    /** dir: up or down (order = failover order and start of the rotation). */
    @Post("/connections/{id}/move/{dir}")
    public SettingsView move(Authentication auth, @PathVariable Long id, @PathVariable String dir) {
        Long uid = CurrentUser.id(auth);
        badRequestOn(() -> {
            store.move(uid, id, "up".equals(dir) ? -1 : 1);
            return null;
        });
        return view(uid);
    }

    /** Rates a built-in sample release with one service; nothing is stored. */
    @Post("/connections/{id}/test")
    public RatingView test(Authentication auth, @PathVariable Long id) {
        try {
            return service.test(CurrentUser.id(auth), id);
        } catch (NoSuchElementException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (AiException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }

    /** provider + the key typed into the form, or connectionId to use that service's stored key. */
    @Serdeable
    public record ModelsRequest(String provider, @Nullable String apiKey, @Nullable Long connectionId) {}

    /** The models the key can use, asked from the provider (not for local servers and Comprehend). */
    @Post("/models")
    public List<RatingClient.ModelOption> models(Authentication auth, @Body ModelsRequest body) {
        RatingClient.Config cfg = badRequestOn(() -> store.probeConfig(CurrentUser.id(auth), body.provider(), body.apiKey(), body.connectionId()));
        try {
            return service.models(cfg);
        } catch (AiException e) {
            throw new ApiException(e.kind == AiException.Kind.UNAVAILABLE ? HttpStatus.BAD_GATEWAY : HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @Post("/rate/{newsId}")
    public RatingView rate(Authentication auth, @PathVariable Long newsId) {
        try {
            return service.rateNow(CurrentUser.id(auth), newsId);
        } catch (NoSuchElementException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (AiException e) {
            throw new ApiException(e.kind == AiException.Kind.CONFIG ? HttpStatus.BAD_REQUEST : HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }

    /** The ratings of the last 24 hours the user sees: own, or shared (scanner catalyst column). */
    @Get("/ratings/recent")
    public List<RatingView> recent(Authentication auth) {
        return NewsRatingRepository.pick(ratings.findVisibleSince(CurrentUser.id(auth), true,
                Instant.now().minusSeconds(86_400))).stream().map(RatingView::of).toList();
    }

    @Serdeable
    public record RotationUpdate(String rotation) {}

    /** Admin: how rating runs pick among all usable services (ROUND_ROBIN or FAILOVER), for the whole instance. */
    @Put("/rotation")
    @Secured("ADMIN")
    public SettingsView rotation(Authentication auth, @Body RotationUpdate body) {
        try {
            rotation.set(body.rotation());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        return view(CurrentUser.id(auth));
    }
}
