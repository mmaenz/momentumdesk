package dev.momentumdesk.common;

import dev.momentumdesk.broker.BrokerException;
import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Maps application exceptions to {"error": "..."} responses. */
public final class ErrorHandlers {
    private static final Logger log = LoggerFactory.getLogger(ErrorHandlers.class);

    private ErrorHandlers() {}

    @Produces
    @Singleton
    @Requires(classes = {ApiException.class, ExceptionHandler.class})
    public static class Api implements ExceptionHandler<ApiException, HttpResponse<ErrorBody>> {
        @Override
        public HttpResponse<ErrorBody> handle(HttpRequest request, ApiException e) {
            return HttpResponse.<ErrorBody>status(e.status()).body(new ErrorBody(e.getMessage()));
        }
    }

    @Produces
    @Singleton
    @Requires(classes = {BrokerException.class, ExceptionHandler.class})
    public static class Broker implements ExceptionHandler<BrokerException, HttpResponse<ErrorBody>> {
        @Override
        public HttpResponse<ErrorBody> handle(HttpRequest request, BrokerException e) {
            log.warn("Broker error: {}", e.getMessage());
            return HttpResponse.<ErrorBody>status(HttpStatus.BAD_GATEWAY).body(new ErrorBody(e.getMessage()));
        }
    }
}
