package sk.testlab.cvicenie09.api;

/** Položka objednávky uložená backendom, nie položka lokálneho mobilného košíka. */
public record OrderItem(String sku, String name, long unitPriceCents,
                        int quantity, long lineTotalCents) {}
