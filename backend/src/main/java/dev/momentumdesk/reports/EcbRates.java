package dev.momentumdesk.reports;

import dev.momentumdesk.common.ApiException;
import io.micronaut.http.HttpStatus;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Official ECB euro reference rates (USD per 1 EUR), as required for converting foreign-currency trades in a German
 * tax return. Weekends and TARGET holidays have no rate; the last published rate before that day is used.
 */
@Singleton
public class EcbRates {
    private static final String URL = "https://data-api.ecb.europa.eu/service/data/EXR/D.USD.EUR.SP00.A?format=csvdata&startPeriod=";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private volatile NavigableMap<LocalDate, BigDecimal> rates = new TreeMap<>();
    private volatile LocalDate loadedFrom;
    private volatile Instant loadedAt = Instant.EPOCH;

    /** USD per EUR on the given day (or the last business day before it). */
    public BigDecimal usdPerEur(LocalDate day) {
        return rateOn(day).getValue();
    }

    /** The rate used for a day and the date it was published (the day itself or the last business day before). */
    public synchronized Map.Entry<LocalDate, BigDecimal> rateOn(LocalDate day) {
        ensure(day);
        Map.Entry<LocalDate, BigDecimal> e = rates.floorEntry(day);
        if (e == null || e.getKey().isBefore(day.minusDays(10))) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "No ECB USD/EUR reference rate for " + day);
        }
        return e;
    }

    /** Converts a USD amount into EUR or USD at the rate of the given day (2 decimals). */
    public BigDecimal fromUsd(BigDecimal usd, String currency, LocalDate day) {
        if (usd == null || "USD".equals(currency)) return usd;
        return usd.divide(usdPerEur(day), 2, java.math.RoundingMode.HALF_UP);
    }

    private void ensure(LocalDate day) {
        boolean covered = loadedFrom != null && !day.isBefore(loadedFrom.plusDays(10))
                && (rates.isEmpty() || !day.isAfter(rates.lastKey()) || loadedAt.isAfter(Instant.now().minus(Duration.ofHours(6))));
        if (covered) return;
        LocalDate from = day.minusDays(15);
        if (loadedFrom != null && loadedFrom.isBefore(from)) from = loadedFrom;
        rates = fetch(from);
        loadedFrom = from;
        loadedAt = Instant.now();
    }

    private NavigableMap<LocalDate, BigDecimal> fetch(LocalDate from) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(URL + from)).timeout(Duration.ofSeconds(30))
                    .header("Accept", "text/csv").GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + res.statusCode());
            return parse(res.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ECB exchange rates unavailable");
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ECB exchange rates unavailable: " + e.getMessage());
        }
    }

    /** SDMX csvdata: header row with TIME_PERIOD and OBS_VALUE columns. */
    static NavigableMap<LocalDate, BigDecimal> parse(String csv) {
        NavigableMap<LocalDate, BigDecimal> out = new TreeMap<>();
        String[] lines = csv.split("\r?\n");
        if (lines.length == 0) return out;
        String[] head = lines[0].split(",", -1);
        int t = -1, v = -1;
        for (int i = 0; i < head.length; i++) {
            if (head[i].equals("TIME_PERIOD")) t = i;
            if (head[i].equals("OBS_VALUE")) v = i;
        }
        if (t < 0 || v < 0) throw new IllegalStateException("unexpected ECB response");
        for (int i = 1; i < lines.length; i++) {
            String[] c = lines[i].split(",", -1);
            if (c.length <= Math.max(t, v) || c[v].isBlank()) continue;
            out.put(LocalDate.parse(c[t]), new BigDecimal(c[v]));
        }
        return out;
    }
}
