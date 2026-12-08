package dev.momentumdesk.news;

import dev.momentumdesk.ai.NewsRating;
import dev.momentumdesk.market.recorder.PriceBarStore;
import dev.momentumdesk.ai.NewsRatingRepository;
import dev.momentumdesk.ai.RatingView;
import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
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

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Controller("/api/news")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class NewsController {
    private final NewsRepository repo;
    private final NewsRatingRepository ratings;
    private final dev.momentumdesk.ai.AiSharing sharing;
    private final NewsService service;
    private final NewsSourceSettings sourceSettings;
    private final PriceBarStore recordings;

    public NewsController(NewsRepository repo, NewsRatingRepository ratings, NewsService service, NewsSourceSettings sourceSettings,
                          PriceBarStore recordings,
                          dev.momentumdesk.ai.AiSharing sharing) {
        this.sharing = sharing;
        this.repo = repo;
        this.ratings = ratings;
        this.service = service;
        this.sourceSettings = sourceSettings;
        this.recordings = recordings;
    }

    @Serdeable
    public record SourceToggle(boolean enabled) {}

    /**
     * symbol: news for one ticker; taggedOnly: skip items without a recognised ticker; source: one adapter id.
     * Each item carries the caller's AI rating, if any.
     */
    @Get
    public List<NewsView> list(Authentication auth, @QueryValue @Nullable String symbol, @QueryValue @Nullable String source,
                               @QueryValue(defaultValue = "true") boolean taggedOnly,
                               @QueryValue(defaultValue = "100") int limit) {
        Pageable page = Pageable.from(0, Math.min(Math.max(limit, 1), 500));
        List<NewsItem> items;
        if (symbol != null && !symbol.isBlank()) {
            items = repo.findBySymbolsContainsOrderByPublishedAtDesc("," + symbol.trim().toUpperCase() + ",", page);
        } else if (source != null && !source.isBlank()) {
            items = repo.findBySourceIdOrderByPublishedAtDesc(source.trim(), page);
        } else {
            items = taggedOnly ? repo.findBySymbolsNotEqualOrderByPublishedAtDesc("", page) : repo.findAllOrderByPublishedAtDesc(page);
        }
        Map<Long, NewsRating> mine = items.isEmpty() ? Map.of()
                : NewsRatingRepository.pick(ratings.findVisible(CurrentUser.id(auth), sharing.enabled(),
                        items.stream().map(NewsItem::id).toList())).stream()
                .collect(Collectors.toMap(NewsRating::newsId, Function.identity(), (a, b) -> a));
        Map<Long, String> recorded = items.isEmpty() ? Map.of() : recordings.states(items.stream().map(NewsItem::id).toList());
        return items.stream().map(n -> {
            NewsRating r = mine.get(n.id());
            return NewsView.of(n, r == null ? null : RatingView.of(r), recorded.get(n.id()));
        }).toList();
    }

    @Get("/sources")
    public List<NewsService.SourceStatus> sources() {
        return service.statuses();
    }

    @Put("/sources/{id}")
    @Secured("ADMIN")
    public List<NewsService.SourceStatus> toggle(@PathVariable String id, @Body SourceToggle body) {
        if (service.adapters().stream().noneMatch(a -> a.id().equals(id))) throw new ApiException(HttpStatus.NOT_FOUND, "unknown source");
        sourceSettings.setEnabled(id, body.enabled());
        if (body.enabled()) service.runNow(id);
        return service.statuses();
    }

    @Post("/sources/{id}/refresh")
    @Secured("ADMIN")
    public List<NewsService.SourceStatus> refresh(@PathVariable String id) {
        service.runNow(id);
        return service.statuses();
    }
}
