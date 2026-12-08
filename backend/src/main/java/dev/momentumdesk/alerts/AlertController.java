package dev.momentumdesk.alerts;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Introspected;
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
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.List;

@Controller("/api/alerts")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AlertController {

    @Serdeable
    @Introspected
    public record AlertRequest(@NotNull @Pattern(regexp = "[A-Za-z.]{1,10}") String symbol,
                               @NotNull @Pattern(regexp = "ABOVE|BELOW") String direction,
                               @NotNull @Positive BigDecimal price) {}

    private final PriceAlertRepository repo;
    private final AlertService service;

    public AlertController(PriceAlertRepository repo, AlertService service) {
        this.repo = repo;
        this.service = service;
    }

    @Get
    public List<PriceAlert> list(Authentication auth) {
        return repo.findByUserIdOrderByCreatedAtDesc(CurrentUser.id(auth));
    }

    @Post
    public PriceAlert create(Authentication auth, @Valid @Body AlertRequest r) {
        PriceAlert a = repo.save(new PriceAlert(null, CurrentUser.id(auth), r.symbol().toUpperCase(), r.direction(),
                r.price(), true, null, null));
        service.reload();
        return a;
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void delete(Authentication auth, @PathVariable Long id) {
        repo.delete(repo.findByIdAndUserId(id, CurrentUser.id(auth)).orElseThrow(() -> ApiException.notFound("Alert")));
        service.reload();
    }
}
