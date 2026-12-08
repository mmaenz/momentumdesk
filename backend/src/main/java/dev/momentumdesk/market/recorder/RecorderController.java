package dev.momentumdesk.market.recorder;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;

/** Price recording settings (timeframe, expiry) and what is stored. Admins only. */
@Controller("/api/admin/recorder")
@Secured("ADMIN")
@ExecuteOn(TaskExecutors.BLOCKING)
public class RecorderController {

    @Serdeable
    public record View(String timeframe, int retentionHours, List<String> timeframes, int minHours, int maxHours,
                       int recording, int symbols, long bars, @Nullable Instant oldest) {}

    @Serdeable
    public record Update(String timeframe, int retentionHours) {}

    private final RecorderSettings settings;
    private final PriceBarStore store;

    public RecorderController(RecorderSettings settings, PriceBarStore store) {
        this.settings = settings;
        this.store = store;
    }

    @Get
    public View get() {
        PriceBarStore.Stats s = store.stats(settings.timeframe());
        return new View(settings.timeframe(), (int) settings.retention().toHours(), RecorderSettings.TIMEFRAMES,
                RecorderSettings.MIN_HOURS, RecorderSettings.MAX_HOURS, s.recording(), s.symbols(),
                s.bars(), s.oldest());
    }

    @Put
    public View update(@Body Update u) {
        settings.set(u.timeframe(), u.retentionHours());
        return get();
    }
}
