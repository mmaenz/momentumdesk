package dev.momentumdesk.broker;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.broker.BrokerModels.*;
import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

@Controller("/api/brokers")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class BrokerController {

    @Serdeable
    public record BrokerAccountView(Long id, BrokerType type, String label, boolean paper, String apiKeyHint,
                                    String ibkrAccountId, String gatewayUrl, Instant createdAt) {
        static BrokerAccountView of(BrokerAccount a) {
            return new BrokerAccountView(a.id(), a.type(), a.label(), a.paper(), a.apiKeyHint(), a.ibkrAccountId(),
                    a.gatewayUrl(), a.createdAt());
        }
    }

    /** apiKey/apiSecret left blank on update keep the stored values. */
    @Serdeable
    @Introspected
    public record BrokerAccountRequest(@NotNull BrokerType type, @NotBlank @Size(max = 100) String label, boolean paper,
                                       @Nullable String apiKey, @Nullable String apiSecret,
                                       @Nullable String ibkrAccountId, @Nullable String gatewayUrl) {}

    private final BrokerAccountRepository accounts;
    private final BrokerSecrets secrets;
    private final OrderService orders;
    private final OrderRecordRepository records;
    private final IbkrGateways gateways;

    public BrokerController(BrokerAccountRepository accounts, BrokerSecrets secrets, OrderService orders,
                            OrderRecordRepository records, IbkrGateways gateways) {
        this.accounts = accounts;
        this.secrets = secrets;
        this.gateways = gateways;
        this.orders = orders;
        this.records = records;
    }

    @Get
    public List<BrokerAccountView> list(Authentication auth) {
        return accounts.findByUserIdOrderByIdAsc(CurrentUser.id(auth)).stream().map(BrokerAccountView::of).toList();
    }

    @Post
    public BrokerAccountView create(Authentication auth, @Valid @Body BrokerAccountRequest r) {
        requireAdminForGateway(auth, r, null);
        if (r.type() == BrokerType.ALPACA && (blankToNull(r.apiKey()) == null || blankToNull(r.apiSecret()) == null)) {
            throw ApiException.badRequest("Alpaca needs an API key and secret");
        }
        // saved first: the keys are sealed for this row (its id is part of the encryption)
        BrokerAccount a = accounts.save(apply(null, CurrentUser.id(auth), r).withCredentials(null, null, null));
        a = accounts.update(withKeys(a, a, r));
        if (a.type() == BrokerType.IBKR) gateways.ensure(a.userId());
        return BrokerAccountView.of(a);
    }

    @Put("/{id}")
    public BrokerAccountView update(Authentication auth, @PathVariable Long id, @Valid @Body BrokerAccountRequest r) {
        BrokerAccount existing = orders.account(CurrentUser.id(auth), id);
        requireAdminForGateway(auth, r, existing.gatewayUrl());
        BrokerAccount a = accounts.update(withKeys(apply(existing, existing.userId(), r), existing, r));
        if (a.type() == BrokerType.IBKR) gateways.ensure(a.userId());
        return BrokerAccountView.of(a);
    }

    /** New key / secret are sealed with the user's key; blank ones keep the stored values (of the same broker type). */
    private BrokerAccount withKeys(BrokerAccount a, BrokerAccount old, BrokerAccountRequest r) {
        boolean same = old.type() == a.type();
        String keyEnc = same ? old.apiKeyEnc() : null;
        String hint = same ? old.apiKeyHint() : null;
        String secretEnc = same ? old.apiSecretEnc() : null;
        String key = blankToNull(r.apiKey());
        if (key != null) {
            keyEnc = secrets.seal(a, key, BrokerSecrets.KEY);
            hint = "…" + key.substring(Math.max(0, key.length() - 4));
        }
        String secret = blankToNull(r.apiSecret());
        if (secret != null) secretEnc = secrets.seal(a, secret, BrokerSecrets.SECRET);
        if (a.type() == BrokerType.IBKR) {
            keyEnc = null;
            secretEnc = null;
            hint = null;
        }
        return a.withCredentials(keyEnc, secretEnc, hint);
    }

    private BrokerAccount apply(BrokerAccount old, Long userId, BrokerAccountRequest r) {
        String keyEnc = old == null ? null : old.apiKeyEnc();
        String hint = old == null ? null : old.apiKeyHint();
        String secretEnc = old == null ? null : old.apiSecretEnc();
        String ibkrAccount = blankToNull(r.ibkrAccountId());
        if (r.type() == BrokerType.IBKR && ibkrAccount == null) throw ApiException.badRequest("IBKR needs an account id");
        return new BrokerAccount(old == null ? null : old.id(), userId, r.type(), r.label().trim(), r.paper(), keyEnc,
                secretEnc, hint, ibkrAccount, blankToNull(r.gatewayUrl()), old == null ? null : old.createdAt());
    }

    /**
     * The server connects to the gateway URL (and accepts self-signed certificates there), so only an admin may point
     * it somewhere else; otherwise any user could make the server call internal addresses.
     */
    private static void requireAdminForGateway(Authentication auth, BrokerAccountRequest r, String current) {
        String wanted = blankToNull(r.gatewayUrl());
        if (wanted == null || wanted.equals(current) || auth.getRoles().contains("ADMIN")) return;
        throw new ApiException(HttpStatus.FORBIDDEN, "Only an administrator can set a custom IBKR gateway URL");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void delete(Authentication auth, @PathVariable Long id) {
        accounts.delete(orders.account(CurrentUser.id(auth), id));
    }

    @Get("/{id}/account")
    public AccountInfo account(Authentication auth, @PathVariable Long id) {
        return orders.connector(CurrentUser.id(auth), id).account();
    }

    @Get("/{id}/positions")
    public List<Position> positions(Authentication auth, @PathVariable Long id) {
        return orders.connector(CurrentUser.id(auth), id).positions();
    }

    @Get("/{id}/orders")
    public List<BrokerOrder> openOrders(Authentication auth, @PathVariable Long id) {
        return orders.connector(CurrentUser.id(auth), id).openOrders();
    }

    @Post("/{id}/orders")
    public OrderResult place(Authentication auth, @PathVariable Long id, @Valid @Body OrderRequest r) {
        return orders.place(CurrentUser.id(auth), id, r);
    }

    @Delete("/{id}/orders/{orderId}")
    @Status(HttpStatus.NO_CONTENT)
    public void cancel(Authentication auth, @PathVariable Long id, @PathVariable String orderId) {
        orders.connector(CurrentUser.id(auth), id).cancel(orderId);
    }

    @Delete("/{id}/positions/{symbol}")
    public OrderResult close(Authentication auth, @PathVariable Long id, @PathVariable String symbol) {
        return orders.connector(CurrentUser.id(auth), id).closePosition(symbol.toUpperCase());
    }

    @Get("/history")
    public List<OrderRecord> history(Authentication auth, @QueryValue(defaultValue = "100") int limit) {
        return records.findByUserIdOrderByCreatedAtDesc(CurrentUser.id(auth), Pageable.from(0, Math.min(Math.max(limit, 1), 500)));
    }
}
