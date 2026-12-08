package dev.momentumdesk.system;

import io.micronaut.data.annotation.DateUpdated;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.core.annotation.Nullable;

import java.time.Instant;

@MappedEntity("system_settings")
public record SystemSetting(@Id String name, String value, boolean secret, @DateUpdated @Nullable Instant updatedAt) {}
