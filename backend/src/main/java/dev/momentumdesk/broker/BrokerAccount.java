package dev.momentumdesk.broker;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;

/** Never serialised to clients (holds encrypted credentials); see BrokerController.BrokerAccountView. */
@MappedEntity("broker_accounts")
public record BrokerAccount(
        @Id @GeneratedValue @Nullable Long id,
        Long userId,
        BrokerType type,
        String label,
        boolean paper,
        @Nullable String apiKeyEnc,
        @Nullable String apiSecretEnc,
        @Nullable String apiKeyHint,
        @Nullable String ibkrAccountId,
        @Nullable String gatewayUrl,
        @DateCreated @Nullable Instant createdAt) {

    public BrokerAccount withCredentials(@Nullable String keyEnc, @Nullable String secretEnc, @Nullable String hint) {
        return new BrokerAccount(id, userId, type, label, paper, keyEnc, secretEnc, hint, ibkrAccountId, gatewayUrl, createdAt);
    }
}
