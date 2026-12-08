package dev.momentumdesk.broker;

import org.junit.jupiter.api.Test;

import static dev.momentumdesk.broker.IbkrMarketDataTest.node;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IbkrAccountCurrencyTest {
    @Test
    void takesTheSummaryCurrency() throws Exception {
        var summary = node("{\"netliquidation\":{\"amount\":10500.5,\"currency\":\"EUR\",\"isNull\":false}}");
        assertEquals("EUR", IbkrBrokerConnector.baseCurrency("U123", summary, node("[]")));
    }

    @Test
    void fallsBackToTheAccountListButNeverGuesses() throws Exception {
        var summary = node("{\"netliquidation\":{\"amount\":10500.5}}");
        var accounts = node("[{\"id\":\"U999\",\"currency\":\"CHF\"},{\"id\":\"U123\",\"currency\":\"eur\"}]");
        assertEquals("EUR", IbkrBrokerConnector.baseCurrency("U123", summary, accounts));
        assertThrows(BrokerException.class, () -> IbkrBrokerConnector.baseCurrency("U123", summary, node("[]")));
    }
}
