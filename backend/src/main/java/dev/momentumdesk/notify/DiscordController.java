package dev.momentumdesk.notify;

import dev.momentumdesk.broker.CredentialCipher;
import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.math.BigDecimal;
import java.time.Instant;

/** The instance's Discord notifications (admin). The webhook URL is write-only: only a hint is returned. */
@Controller("/api/admin/discord")
@Secured("ADMIN")
@ExecuteOn(TaskExecutors.BLOCKING)
public class DiscordController {

    @Serdeable
    public record View(boolean configured, @Nullable String webhookHint, boolean enabled, int minScore,
                       int maxAgeMinutes, @Nullable BigDecimal minPrice, @Nullable BigDecimal maxPrice,
                       @Nullable Instant lastSentAt, @Nullable String lastError) {
        static View of(DiscordSettings s) {
            return new View(s.configured(), s.webhookHint(), s.enabled(), s.minScore(), s.maxAgeMinutes(),
                    s.minPrice(), s.maxPrice(), s.lastSentAt(), s.lastError());
        }
    }

    /** webhookUrl: null keeps the stored one, "" removes it (and turns notifications off). Prices: USD, null = none. */
    @Serdeable
    @Introspected
    public record Update(@Nullable String webhookUrl, boolean enabled, @Min(4) @Max(5) int minScore,
                         @Min(5) @Max(1440) int maxAgeMinutes, @Nullable @DecimalMin("0") BigDecimal minPrice,
                         @Nullable @DecimalMin("0") BigDecimal maxPrice) {}

    private final DiscordStore store;
    private final DiscordNotifier notifier;
    private final CredentialCipher cipher;

    public DiscordController(DiscordStore store, DiscordNotifier notifier, CredentialCipher cipher) {
        this.store = store;
        this.notifier = notifier;
        this.cipher = cipher;
    }

    @Get
    public View get() {
        return View.of(store.get());
    }

    @Put
    public View update(@Valid @Body Update r) {
        if (r.minPrice() != null && r.maxPrice() != null && r.minPrice().compareTo(r.maxPrice()) > 0) {
            throw ApiException.badRequest("The minimum price must not be above the maximum");
        }
        DiscordSettings cur = store.get();
        String enc = cur.webhookEnc();
        String hint = cur.webhookHint();
        if (r.webhookUrl() != null) {
            String url = r.webhookUrl().strip();
            if (url.isEmpty()) {
                enc = null;
                hint = null;
            } else {
                if (!DiscordWebhook.valid(url)) {
                    throw ApiException.badRequest("Not a Discord webhook URL (https://discord.com/api/webhooks/…)");
                }
                enc = cipher.encrypt(url, DiscordSettings.AAD);
                hint = DiscordWebhook.hint(url);
            }
        }
        if (r.enabled() && enc == null) throw ApiException.badRequest("Enter a webhook URL first");
        return View.of(store.save(new DiscordSettings(enc, hint, r.enabled() && enc != null, r.minScore(),
                r.maxAgeMinutes(), r.minPrice(), r.maxPrice(), null, null)));
    }

    /** Sends a test message to the stored webhook now. */
    @Post("/test")
    public View test() {
        DiscordSettings s = store.get();
        if (!s.configured()) throw ApiException.badRequest("Enter and save a webhook URL first");
        try {
            notifier.send(s, DiscordWebhook.testMessage());
        } catch (DiscordWebhook.SendException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        return View.of(store.get());
    }
}
