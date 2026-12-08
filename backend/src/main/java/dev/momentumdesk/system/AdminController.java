package dev.momentumdesk.system;

import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import dev.momentumdesk.common.ApiException;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Instance-wide API keys. Admins only. */
@Controller("/api/admin")
@Secured("ADMIN")
@ExecuteOn(TaskExecutors.BLOCKING)
public class AdminController {
    private final ApiKeyService keys;

    public AdminController(ApiKeyService keys) {
        this.keys = keys;
    }

    @Get("/api-keys")
    public List<ApiKeyService.KeyView> list() {
        return keys.views();
    }

    /** Body: {"ALPACA_DATA_KEY": "...", "FMP_API_KEY": ""} — omitted names stay unchanged, "" removes a value. */
    @Put("/api-keys")
    public List<ApiKeyService.KeyView> update(@Body Map<String, String> body) {
        Map<ApiKey, String> values = new EnumMap<>(ApiKey.class);
        body.forEach((name, value) -> {
            try {
                ApiKey k = ApiKey.valueOf(name);
                if (value != null && value.length() > 512) throw ApiException.badRequest(name + " is too long");
                values.put(k, value);
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("Unknown key " + name);
            }
        });
        keys.update(values);
        return keys.views();
    }
}
