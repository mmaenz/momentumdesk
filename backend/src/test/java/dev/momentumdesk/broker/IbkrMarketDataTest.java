package dev.momentumdesk.broker;

import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Snapshot;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IbkrMarketDataTest {
    static final JsonMapper JSON = JsonMapper.createDefault();

    static JsonNode node(String s) throws Exception {
        return JSON.readValue(s, JsonNode.class);
    }

    @Test
    void parsesGatewayNumbers() {
        assertEquals(12.5, IbkrBrokerConnector.num("C12.5"));
        assertEquals(3.2, IbkrBrokerConnector.num("H3.20"));
        assertEquals(1_250_000, IbkrBrokerConnector.num("1.25M"), 0.001);
        assertEquals(12_300, IbkrBrokerConnector.num("12.3K"), 0.001);
        assertEquals(1234.5, IbkrBrokerConnector.num("1,234.5"));
        assertEquals(0, IbkrBrokerConnector.num(null));
        assertEquals(0, IbkrBrokerConnector.num("N/A"));
    }

    @Test
    void parsesHistorySortedWithVolumeFactor() throws Exception {
        JsonNode n = node("""
                {"symbol":"ABCD","volumeFactor":100,"data":[
                  {"o":2.1,"c":2.3,"h":2.4,"l":2.0,"v":12,"t":1765290660000},
                  {"o":2.0,"c":2.1,"h":2.2,"l":1.9,"v":5.5,"t":1765290600000}]}""");
        List<Bar> bars = IbkrBrokerConnector.parseHistory(n, "5Min");
        assertEquals(2, bars.size());
        assertEquals(Instant.ofEpochMilli(1765290600000L), bars.get(0).t());
        assertEquals(550, bars.get(0).v());
        assertEquals(1200, bars.get(1).v());
        assertEquals(2.3, bars.get(1).c());
    }

    @Test
    void snapshotBuildsDayAndPreviousBar() throws Exception {
        JsonNode s = node("""
                {"conid":1,"31":"C4.50","84":"4.49","86":"4.51","7295":"4.00","70":"4.80","71":"3.90",
                 "7762":"2500000","7741":"3.00"}""");
        Snapshot snap = IbkrBrokerConnector.parseSnapshot("ABCD", s, Instant.parse("2026-12-07T15:00:00Z"));
        assertEquals(4.5, snap.lastPrice());
        assertEquals(4.49, snap.bid());
        assertEquals(4.51, snap.ask());
        assertEquals(2_500_000, snap.dailyBar().v());
        assertEquals(4.8, snap.dailyBar().h());
        assertEquals(3.0, snap.prevDailyBar().c());
    }

    @Test
    void snapshotWithoutDataHasNoBars() throws Exception {
        Snapshot snap = IbkrBrokerConnector.parseSnapshot("ABCD", node("{\"conid\":1}"), Instant.now());
        assertEquals(0, snap.lastPrice());
        assertNull(snap.dailyBar());
        assertNull(snap.prevDailyBar());
    }
}
