package dev.momentumdesk.broker;

import dev.momentumdesk.broker.BrokerModels.*;
import dev.momentumdesk.common.ApiException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OrderTest {
    private static BigDecimal d(String s) { return new BigDecimal(s); }

    private static OrderRequest buy(String limit, String stop, String target) {
        return new OrderRequest("abcd", Side.BUY, 100, OrderType.LIMIT, d(limit),
                stop == null ? null : d(stop), target == null ? null : d(target), TimeInForce.DAY, false);
    }

    @Test
    void roundsToTickSize() {
        OrderRequest r = OrderValidator.normalize(buy("5.1234", "4.9051", "5.6789"));
        assertEquals("ABCD", r.symbol());
        assertEquals(d("5.12"), r.limitPrice());
        assertEquals(d("4.91"), r.stopLoss());
        assertEquals(d("5.68"), r.takeProfit());
        assertEquals(d("0.1235"), OrderValidator.tick(d("0.12345")));
    }

    @Test
    void rejectsInvertedBracket() {
        assertThrows(ApiException.class, () -> OrderValidator.normalize(buy("5.00", "5.10", "6.00")));
        assertThrows(ApiException.class, () -> OrderValidator.normalize(buy("5.00", "4.80", "4.90")));
        OrderRequest shortSell = new OrderRequest("X", Side.SELL, 10, OrderType.LIMIT, d("5"), d("5.5"), d("4"), null, false);
        assertDoesNotThrow(() -> OrderValidator.normalize(shortSell));
    }

    @Test
    void alpacaBracketBody() {
        Map<String, Object> body = AlpacaBrokerConnector.buildOrderBody(OrderValidator.normalize(buy("5", "4.8", "5.4")));
        assertEquals("bracket", body.get("order_class"));
        assertEquals("buy", body.get("side"));
        assertEquals(Map.of("stop_price", "4.80"), body.get("stop_loss"));
        assertEquals(Map.of("limit_price", "5.40"), body.get("take_profit"));
        assertEquals("oto", AlpacaBrokerConnector.buildOrderBody(OrderValidator.normalize(buy("5", "4.8", null))).get("order_class"));
    }

    @Test
    void alpacaRejectsBracketInExtendedHours() {
        OrderRequest r = new OrderRequest("X", Side.BUY, 1, OrderType.LIMIT, d("5"), d("4.5"), null, TimeInForce.DAY, true);
        assertThrows(BrokerException.class, () -> AlpacaBrokerConnector.buildOrderBody(r));
    }

    @Test
    void ibkrBracketLinksChildren() {
        List<Map<String, Object>> orders = IbkrBrokerConnector.buildOrders(OrderValidator.normalize(buy("5", "4.8", "5.4")), 42L, "DU123");
        assertEquals(3, orders.size());
        Object ref = orders.get(0).get("cOID");
        assertEquals("LMT", orders.get(0).get("orderType"));
        assertEquals("STP", orders.get(1).get("orderType"));
        assertEquals("SELL", orders.get(1).get("side"));
        assertEquals(ref, orders.get(1).get("parentId"));
        assertEquals(ref, orders.get(2).get("parentId"));
    }

    @Test
    void cipherRoundTrip() {
        byte[] k = new byte[32];
        k[0] = 7;
        CredentialCipher c = new CredentialCipher(Base64.getEncoder().encodeToString(k));
        String enc = c.encrypt("secret-key", "test:1");
        assertNotEquals("secret-key", enc);
        assertEquals("secret-key", c.decrypt(enc, "test:1"));
    }
}
