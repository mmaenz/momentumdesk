package dev.momentumdesk.broker;

import dev.momentumdesk.common.HttpCallException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IbkrLoginStateTest {
    @Test
    void gateway401MeansNotLoggedInOtherErrorsDoNot() {
        // what BrokerException.wrap makes of the gateway's 401 before the IBKR login
        BrokerException notLoggedIn = new BrokerException("IBKR 401: error", new HttpCallException(401, ""));
        assertTrue(IbkrBrokerConnector.isUnauthorized(notLoggedIn));
        assertFalse(IbkrBrokerConnector.isUnauthorized(new BrokerException("IBKR 500: error", new HttpCallException(500, ""))));
        // not reachable yet (container still starting)
        assertFalse(IbkrBrokerConnector.isUnauthorized(new BrokerException("IBKR unreachable: Connection refused",
                new java.net.ConnectException("Connection refused"))));
    }
}
