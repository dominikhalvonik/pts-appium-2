package sk.testlab.cvicenie09.api;

import java.util.List;
import java.util.Objects;

/** Telo POST /orders. ShopApi ho serializuje ako snake_case JSON, nie ako formulár. */
public record OrderRequest(List<Item> items, String couponCode, String deliveryMethod,
                           Customer customer, boolean acceptTerms,
                           long expectedTotalCents, String note) {
    public OrderRequest {
        items = List.copyOf(items);
        Objects.requireNonNull(couponCode);
        Objects.requireNonNull(deliveryMethod);
        Objects.requireNonNull(customer);
        Objects.requireNonNull(note);
    }

    /** Referenčný scenár zo špecifikácie: 8970 - 897 + 490 = 8563 centov. */
    public static OrderRequest reference(String email, String note) {
        return new OrderRequest(
            List.of(new Item("KB-001", 2), new Item("MS-001", 1)),
            "STUDENT10", "courier",
            new Customer("Testovací Študent", email, "Testovacia 12", "Žilina", "01001"),
            true, 8563, note);
    }

    /** Platná zmena obsahu pri zachovaní sumy; vhodná na test konfliktu idempotencie. */
    public OrderRequest withNote(String changedNote) {
        return new OrderRequest(items, couponCode, deliveryMethod, customer,
            acceptTerms, expectedTotalCents, changedNote);
    }

    public record Item(String sku, int quantity) {}

    public record Customer(String name, String email, String address,
                           String city, String postalCode) {}
}
