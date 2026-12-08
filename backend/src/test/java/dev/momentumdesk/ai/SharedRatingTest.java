package dev.momentumdesk.ai;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SharedRatingTest {

    private static NewsRating r(long news, Long user, int score) {
        return new NewsRating(null, news, user, (short) score, "OTHER", "s", null, "ANTHROPIC", "m", null, 7L, Instant.now());
    }

    @Test
    void ownRatingWinsOverShared() {
        List<NewsRating> picked = NewsRatingRepository.pick(List.of(r(1, null, 4), r(1, 5L, 2), r(2, null, 5), r(3, 5L, 1), r(3, null, 3)));
        assertEquals((short) 3, (short) picked.size());
        assertEquals((short) 2, (short) picked.stream().filter(x -> x.newsId() == 1).findFirst().orElseThrow().score().shortValue());
        assertEquals((short) 5, (short) picked.stream().filter(x -> x.newsId() == 2).findFirst().orElseThrow().score().shortValue());
        assertEquals((short) 1, (short) picked.stream().filter(x -> x.newsId() == 3).findFirst().orElseThrow().score().shortValue());
    }

    @Test
    void viewMarksShared() {
        assertTrue(RatingView.of(r(1, null, 4)).shared());
        assertFalse(RatingView.of(r(1, 5L, 4)).shared());
    }
}
