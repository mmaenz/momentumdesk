package dev.momentumdesk.reports;

import dev.momentumdesk.auth.CurrentUser;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;

import java.util.List;
import java.util.Locale;

/** Annual tax report: JSON preview, PDF and plain CSV (trades + summary). */
@Controller("/api/reports/tax")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class ReportController {
    private final TaxReportService service;

    public ReportController(TaxReportService service) {
        this.service = service;
    }

    @Get("/years")
    public List<Integer> years(Authentication auth) {
        return service.years(CurrentUser.id(auth));
    }

    @Get("/{year}")
    /** paper=true includes trades of paper (simulated) accounts; left out by default. */
    public TaxReport report(Authentication auth, @PathVariable int year, @QueryValue(defaultValue = "USD") String currency,
                           @QueryValue(defaultValue = "false") boolean paper) {
        return service.build(CurrentUser.id(auth), year, currency.toUpperCase(Locale.ROOT), paper);
    }

    @Get("/{year}/pdf")
    public HttpResponse<byte[]> pdf(Authentication auth, @PathVariable int year, @QueryValue(defaultValue = "USD") String currency,
                                      @QueryValue(defaultValue = "false") boolean paper) {
        TaxReport r = report(auth, year, currency, paper);
        return file(TaxReportPdf.render(r), MediaType.of("application/pdf"), name(r, "tax-report") + ".pdf");
    }

    @Get("/{year}/trades.csv")
    public HttpResponse<byte[]> tradesCsv(Authentication auth, @PathVariable int year, @QueryValue(defaultValue = "USD") String currency,
                                      @QueryValue(defaultValue = "false") boolean paper) {
        TaxReport r = report(auth, year, currency, paper);
        return file(CsvExport.trades(r), MediaType.of("text/csv; charset=utf-8"), name(r, "trades") + ".csv");
    }

    @Get("/{year}/summary.csv")
    public HttpResponse<byte[]> summaryCsv(Authentication auth, @PathVariable int year, @QueryValue(defaultValue = "USD") String currency,
                                      @QueryValue(defaultValue = "false") boolean paper) {
        TaxReport r = report(auth, year, currency, paper);
        return file(CsvExport.summary(r), MediaType.of("text/csv; charset=utf-8"), name(r, "tax-summary") + ".csv");
    }

    private static String name(TaxReport r, String kind) {
        return "momentumdesk-" + kind + "-" + r.year() + "-" + r.currency().toLowerCase(Locale.ROOT);
    }

    private static HttpResponse<byte[]> file(byte[] body, MediaType type, String filename) {
        return HttpResponse.ok(body).contentType(type)
                .header("Content-Disposition", "attachment; filename=\"" + filename + "\"")
                .header("Cache-Control", "no-store");
    }
}
