package dev.momentumdesk.watchlist;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

@Controller("/api/watchlist")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class WatchlistController {

    @Serdeable
    @Introspected
    public record AddRequest(@NotNull @Pattern(regexp = "[A-Za-z.]{1,10}") String symbol, @Nullable @Size(max = 255) String note) {}

    private final WatchlistRepository repo;

    public WatchlistController(WatchlistRepository repo) {
        this.repo = repo;
    }

    @Get
    public List<WatchlistItem> list(Authentication auth) {
        return repo.findByUserIdOrderByCreatedAtDesc(CurrentUser.id(auth));
    }

    @Post
    public WatchlistItem add(Authentication auth, @Valid @Body AddRequest r) {
        Long uid = CurrentUser.id(auth);
        String sym = r.symbol().toUpperCase();
        return repo.findByUserIdAndSymbol(uid, sym)
                .map(w -> repo.update(new WatchlistItem(w.id(), uid, sym, r.note(), w.createdAt())))
                .orElseGet(() -> repo.save(new WatchlistItem(null, uid, sym, r.note(), null)));
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void remove(Authentication auth, @PathVariable Long id) {
        repo.delete(repo.findByIdAndUserId(id, CurrentUser.id(auth)).orElseThrow(() -> ApiException.notFound("Watchlist item")));
    }
}
