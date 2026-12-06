package sk.testlab.cvicenie09.api;

import java.util.List;

/** Zoznam API vracia súhrny; úplné položky sa načítavajú cez order(uuid). */
public record OrderPage(List<Summary> orders, int page, int pageSize, int total) {
    public OrderPage {
        orders = List.copyOf(orders);
    }

    public record Summary(String id, String orderNumber, String status,
                          String currency, long totalCents) {}
}
