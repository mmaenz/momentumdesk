package dev.momentumdesk.realtime;

/** A signed-in window of the user connected (opened the app) or disconnected (closed, reloaded, lost network). */
public record UserPresence(Long userId, boolean connected) {}
