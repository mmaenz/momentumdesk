package dev.momentumdesk.system;

import java.util.Set;

/** Published after an admin changed API keys. */
public record ApiKeysChanged(Set<ApiKey> changed) {}
