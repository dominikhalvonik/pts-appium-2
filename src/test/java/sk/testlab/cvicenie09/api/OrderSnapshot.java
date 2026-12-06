package sk.testlab.cvicenie09.api;

import java.util.List;

/** API používa ploché customer_* polia; položky obsahujú samostatné množstvá a ceny. */
public record OrderSnapshot(String id, String orderNumber, String status, String currency,
                            int workspaceId, int userId,
                            long subtotalCents, long discountCents, long shippingCents,
                            long totalCents, String couponCode, String deliveryMethod,
                            String customerName, String customerEmail,
                            String addressLine, String city, String postalCode,
                            String note, List<OrderItem> items) {
    public OrderSnapshot {
        items = List.copyOf(items);
    }
}
