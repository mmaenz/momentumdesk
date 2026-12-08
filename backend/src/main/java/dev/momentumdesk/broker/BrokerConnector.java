package dev.momentumdesk.broker;

import dev.momentumdesk.broker.BrokerModels.*;

import java.util.List;

public interface BrokerConnector {
    AccountInfo account();

    List<Position> positions();

    List<BrokerOrder> openOrders();

    OrderResult place(OrderRequest request);

    void cancel(String orderId);

    /** Flattens a position with a market order. */
    OrderResult closePosition(String symbol);

    /** Complete execution history, oldest first. */
    default List<Fill> fills() {
        throw new BrokerException("This broker does not provide an execution history through its API");
    }
}
