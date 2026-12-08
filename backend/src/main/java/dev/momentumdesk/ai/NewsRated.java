package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;

/** An AI rating of a news item was stored (score 1 = very negative … 5 = very positive). */
public record NewsRated(NewsItem item, int score) {}
