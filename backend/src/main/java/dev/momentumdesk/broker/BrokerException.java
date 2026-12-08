package dev.momentumdesk.broker;

import dev.momentumdesk.common.HttpCallException;

import java.util.function.Supplier;

public class BrokerException extends RuntimeException {
    public BrokerException(String message) {
        super(message);
    }

    public BrokerException(String message, Throwable cause) {
        super(message, cause);
    }

    /** Runs a broker HTTP call and turns transport/HTTP errors into a readable BrokerException. */
    public static <T> T wrap(String broker, Supplier<T> call) {
        try {
            return call.get();
        } catch (BrokerException e) {
            throw e;
        } catch (HttpCallException e) {
            String body = e.body();
            throw new BrokerException(broker + " " + e.status() + ": " + (body == null || body.isBlank() ? "error" : body.strip()), e);
        } catch (Exception e) {
            throw new BrokerException(broker + " unreachable: " + e.getMessage(), e);
        }
    }
}
