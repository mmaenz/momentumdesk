package dev.momentumdesk.profile;

import jakarta.inject.Singleton;

@Singleton
public class SettingsService {
    private final UserSettingsRepository repo;

    public SettingsService(UserSettingsRepository repo) {
        this.repo = repo;
    }

    public UserSettings forUser(Long userId) {
        return repo.findById(userId).orElseGet(() -> repo.save(UserSettings.defaults(userId)));
    }

    public UserSettings update(UserSettings s) {
        forUser(s.userId());
        return repo.update(s);
    }
}
