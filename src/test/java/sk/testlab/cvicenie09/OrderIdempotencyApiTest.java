package sk.testlab.cvicenie09;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import sk.testlab.cvicenie09.api.Fixture;
import sk.testlab.cvicenie09.api.OrderItem;
import sk.testlab.cvicenie09.api.OrderPage;
import sk.testlab.cvicenie09.api.OrderRequest;
import sk.testlab.cvicenie09.api.OrderResult;
import sk.testlab.cvicenie09.api.OrderSnapshot;
import sk.testlab.cvicenie09.api.ProductSnapshot;
import sk.testlab.cvicenie09.api.ShopApi;
import sk.testlab.cvicenie09.support.TestConfig;

/** Živý API scenár; nepotrebuje Appium server ani emulátor. Potrebuje PHP/MariaDB a test API. */
@Tag("api")
class OrderIdempotencyApiTest {
    @Test
    @DisplayName("Rovnaký kľúč vytvorí iba jednu objednávku; zmena tela má konflikt 409")
    void oneKeyCreatesOneOrderAndDecrementsStockOnce() throws Exception {
        TestConfig config = TestConfig.load();
        ShopApi admin = new ShopApi(config.apiBaseUrl(), config.apiTestKey(), config.httpTimeoutSeconds());
        admin.health();

        // JUnit zachová pôvodnú assertion aj prípadnú potlačenú chybu cleanupu.
        try (Fixture fixture = admin.createFixture()) {
            ShopApi api = fixture.api();
            System.out.println("[API] Izolovaný priestor: " + fixture.workspaceCode());
            Map<String, Integer> initialStock = stock(api.products());
            assertEquals(100, initialStock.get("KB-001"), "Fixture musí začínať so 100 klávesnicami.");
            assertEquals(100, initialStock.get("MS-001"), "Fixture musí začínať so 100 myšami.");
            assertEquals(0, api.orders().total(), "Nový účet nesmie mať cudzie/staré objednávky.");

            String note = "cvicenie09-idempotencia-" + UUID.randomUUID();
            OrderRequest request = OrderRequest.reference(fixture.email(), note);
            String key = UUID.randomUUID().toString();

            OrderResult first = api.createOrder(request, key, 201);
            assertFalse(first.replayed());
            assertReference(first.order(), fixture.email(), note);
            assertEquals(4, UUID.fromString(first.order().id()).version(), "Backend vytvára UUID v4.");
            String uuid = first.order().id();
            System.out.println("[API] Vytvorená objednávka: " + uuid);
            Map<String, Integer> expectedStock = new TreeMap<>(initialStock);
            expectedStock.put("KB-001", 98);
            expectedStock.put("MS-001", 99);
            assertEquals(expectedStock, stock(api.products()), "Prvá objednávka odpočíta iba 2 KB a 1 MS.");
            assertOneOrder(api.orders(), uuid);

            // Je to zámerná druhá POST požiadavka testu, nie automatický transportný retry.
            OrderResult replay = api.createOrder(request, key, 200);
            assertTrue(replay.replayed());
            assertEquals(uuid, replay.order().id(), "Rovnaký kľúč a telo musia vrátiť presne pôvodné UUID.");
            assertReference(replay.order(), fixture.email(), note);
            assertEquals(expectedStock, stock(api.products()), "Replay nesmie druhýkrát znížiť sklad.");
            assertOneOrder(api.orders(), uuid);

            // Meníme platnú poznámku, nie cenu: očakávame IDEMPOTENCY_CONFLICT, nie PRICE_CHANGED.
            api.expectIdempotencyConflict(request.withNote(note + " - zmenený obsah"), key);
            assertEquals(expectedStock, stock(api.products()), "Konflikt nesmie meniť sklad.");
            assertOneOrder(api.orders(), uuid);
            assertReference(api.order(uuid), fixture.email(), note);
        }
    }

    private static Map<String, Integer> stock(List<ProductSnapshot> products) {
        return products.stream().collect(Collectors.toMap(ProductSnapshot::sku,
            ProductSnapshot::stock, (a, b) -> { throw new AssertionError("Duplicitné SKU."); }, TreeMap::new));
    }

    private static void assertOneOrder(OrderPage page, String uuid) {
        assertAll("Jediná objednávka po operácii",
            () -> assertEquals(1, page.total()),
            () -> assertEquals(1, page.orders().size()),
            () -> assertEquals(List.of(uuid), page.orders().stream().map(OrderPage.Summary::id).toList()),
            () -> assertEquals(1, page.page()));
    }

    private static void assertReference(OrderSnapshot order, String email, String note) {
        // Očakávania sú zo špecifikácie; nepreberáme total z quote ani z odpovede prvého POST.
        assertAll("Referenčná objednávka zo špecifikácie",
            () -> assertEquals("created", order.status()),
            () -> assertEquals("EUR", order.currency()),
            () -> assertEquals(8970L, order.subtotalCents()),
            () -> assertEquals(897L, order.discountCents()),
            () -> assertEquals(490L, order.shippingCents()),
            () -> assertEquals(8563L, order.totalCents()),
            () -> assertEquals("STUDENT10", order.couponCode()),
            () -> assertEquals("courier", order.deliveryMethod()),
            () -> assertEquals(email, order.customerEmail()),
            () -> assertEquals("Testovací Študent", order.customerName()),
            () -> assertEquals("Testovacia 12", order.addressLine()),
            () -> assertEquals("Žilina", order.city()),
            () -> assertEquals("01001", order.postalCode()),
            () -> assertEquals(note, order.note()),
            () -> assertEquals(2, order.items().size()));
        Map<String, OrderItem> items = order.items().stream()
            .collect(Collectors.toMap(OrderItem::sku, Function.identity()));
        assertEquals(Map.of(
            "KB-001", new OrderItem("KB-001", "Mechanická klávesnica", 3490, 2, 6980),
            "MS-001", new OrderItem("MS-001", "Bezdrôtová myš", 1990, 1, 1990)), items);
    }
}
