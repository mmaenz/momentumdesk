package dev.momentumdesk.news.source;

import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AlpacaNewsStreamTest {
    static final JsonMapper JSON = JsonMapper.createDefault();

    @Test
    void newsMessageBecomesTheSameDraftAsThePoll() throws Exception {
        // shape from Alpaca's docs (streaming-real-time-news)
        JsonNode m = JSON.readValue("""
                {"T":"n","id":24918784,"headline":"Corsair Reports Purchase Of Majority Ownership In iDisplay, No Terms Disclosed",
                 "summary":"Corsair Gaming, Inc. (NASDAQ:&lt;a class=\\"ticker\\" href=\\"x\\"&gt;CRSR&lt;/a&gt;) today announced",
                 "author":"Benzinga Newsdesk","created_at":"2022-01-05T22:00:37Z","updated_at":"2022-01-05T22:00:38Z",
                 "content":"<p>Corsair Gaming</p>","symbols":["CRSR"],"source":"benzinga",
                 "url":"https://www.benzinga.com/m-a/22/01/24918784/corsair-reports-purchase"}""", JsonNode.class);
        NewsAdapter.Draft d = AlpacaNewsStream.draft(m);
        assertNotNull(d);
        assertEquals("Corsair Reports Purchase Of Majority Ownership In iDisplay, No Terms Disclosed", d.title());
        assertEquals("https://www.benzinga.com/m-a/22/01/24918784/corsair-reports-purchase", d.url());
        assertEquals(List.of("CRSR"), d.symbols());
        assertEquals(Instant.parse("2022-01-05T22:00:37Z"), d.published());
        assertEquals(NewsAdapter.Kind.NEWS, d.kind());
        assertFalse(d.summary().contains("<"), d.summary());
    }

    @Test
    void messagesWithoutLinkOrHeadlineAreSkipped() throws Exception {
        assertNull(AlpacaNewsStream.draft(JSON.readValue("{\"T\":\"n\",\"headline\":\"x\",\"url\":\"\"}", JsonNode.class)));
        assertNull(AlpacaNewsStream.draft(JSON.readValue("{\"T\":\"n\",\"url\":\"https://a.b/c\"}", JsonNode.class)));
    }
}
