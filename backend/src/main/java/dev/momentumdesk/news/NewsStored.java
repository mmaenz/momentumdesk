package dev.momentumdesk.news;

/** Published after a new item was saved. */
public record NewsStored(NewsItem item) {}
