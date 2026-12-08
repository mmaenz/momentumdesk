package dev.momentumdesk.common;

import dev.momentumdesk.auth.UserRepository;
import dev.momentumdesk.config.AppConfig;
import dev.momentumdesk.system.ApiKeyService;
import dev.momentumdesk.market.MarketClock;
import dev.momentumdesk.market.MarketStreamService;
import dev.momentumdesk.market.SecDirectory;
import dev.momentumdesk.news.NewsService;
import dev.momentumdesk.realtime.Hub;
import dev.momentumdesk.scanner.ScannerService;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

@Controller("/api/system")
@io.micronaut.scheduling.annotation.ExecuteOn(io.micronaut.scheduling.TaskExecutors.BLOCKING)
@Secured(SecurityRule.IS_ANONYMOUS)
public class SystemController {

    @Serdeable
    public record Status(boolean initialized, String session, boolean marketDataConfigured, String streamStatus, Set<String> streamSymbols,
                         Instant scannerUpdatedAt, String scannerError, int scannerUniverse, boolean secDirectoryLoaded,
                         Map<String, String> newsFeedErrors, String snapshotFeed,
                         int browserConnections) {}

    private final AppConfig config;
    private final MarketStreamService stream;
    private final ScannerService scanner;
    private final SecDirectory sec;
    private final NewsService news;
    private final Hub hub;
    private final ApiKeyService keys;
    private final UserRepository users;

    public SystemController(AppConfig config, MarketStreamService stream, ScannerService scanner, SecDirectory sec,
                            NewsService news, Hub hub, ApiKeyService keys, UserRepository users) {
        this.keys = keys;
        this.users = users;
        this.config = config;
        this.stream = stream;
        this.scanner = scanner;
        this.sec = sec;
        this.news = news;
        this.hub = hub;
    }

    @Get("/status")
    public Status status() {
        return new Status(users.count() > 0, MarketClock.session(Instant.now()).name(), keys.alpacaConfigured(), stream.status(),
                stream.subscribedSymbols(), scanner.updatedAt(), scanner.lastError(), scanner.latest().size(),
                sec.loaded(), news.feedErrors(), config.market().snapshotFeed(),
                hub.connections());
    }
}
