package dev.momentumdesk.common;

import io.micronaut.serde.annotation.Serdeable;

@Serdeable
public record ErrorBody(String error) {}
