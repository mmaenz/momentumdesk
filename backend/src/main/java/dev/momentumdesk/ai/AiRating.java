package dev.momentumdesk.ai;

/** What a model answered, validated: score 1..5, catalyst from {@link RatingPrompt#CATALYSTS}, short summary. */
public record AiRating(int score, String catalyst, String summary) {}
