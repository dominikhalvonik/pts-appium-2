package sk.testlab.cvicenie09.api;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Lokálny HTTP stub overuje Java klienta, hlavičky, routovanie a cleanup.
 * Neoveruje pôvodné PHP, SQL, Docker, mobilnú aplikáciu ani Appium server.
 */
@Tag("offline")
class ShopApiContractTest {
    private static final String TEST_KEY = "offline-test-api-key-0123456789abcdef";
    private static final String WORKSPACE = "run-0123456789abcdef01234567";
    private static final String EMAIL = WORKSPACE + "@example.test";
    private static final String PASSWORD = "offline-fixture-password-42";
    private static final String TOKEN = "a".repeat(64);
    private static final String UUID = "12345678-1234-4123-8123-123456789012";
    private static final String KEY = "offline-order-key-12345678";

    @Test
    @DisplayName("HTTP kontrakt: podpriečinok, kľúč, bearer, UTF-8 telo, integer centy a jediný cleanup")
    void authenticatesAndUsesScopedHeadersAndDeletesOnlyOwnFixture() throws Exception {
        List<String> secrets = new ArrayList<>();
        try (ContractBackend backend = new ContractBackend()) {
            ShopApi api = new ShopApi(backend.baseUrl(), TEST_KEY, 3, secrets::add);
            api.health();
            Fixture fixture = api.createFixture();
            try (fixture) {
                assertEquals(WORKSPACE, fixture.workspaceCode());
                assertEquals(EMAIL, fixture.email());
                assertEquals(PASSWORD, fixture.password());
                assertEquals(100, fixture.api().product("KB-001").stock());
                OrderResult result = fixture.api().createOrder(OrderRequest.reference(EMAIL, "Žilina – skúška"), KEY, 201);
                assertEquals(UUID, result.order().id());
                assertEquals(8563, result.order().totalCents());
                assertEquals("Žilina", result.order().city());
                assertFalse(result.replayed());
                assertFalse(fixture.toString().contains(PASSWORD));
                assertFalse(fixture.toString().contains(TOKEN));
                assertFalse(fixture.api().toString().contains(TEST_KEY));
            }
            fixture.close();
            assertEquals(1, backend.deletes.get(), "close musí byť idempotentné na úrovni fixture objektu.");
            assertThrows(IllegalStateException.class, fixture::api);
            assertTrue(secrets.containsAll(List.of(TEST_KEY, PASSWORD, TOKEN)));
            backend.assertNoHandlerFailure();
        }
    }

    @ParameterizedTest
    @EnumSource(value = TokenMode.class, names = {"UNAUTHORIZED", "MALFORMED"})
    @DisplayName("Zlyhanie tokenu odstráni už vytvorený priestor a nevypíše odpoveď s heslom")
    void cleansFixtureIfAuthenticationFails(TokenMode mode) throws Exception {
        try (ContractBackend backend = new ContractBackend()) {
            backend.tokenMode = mode;
            ShopApi api = new ShopApi(backend.baseUrl(), TEST_KEY, 3);
            AssertionError failure = assertThrows(AssertionError.class, api::createFixture);
            assertFalse(failure.toString().contains(PASSWORD));
            assertFalse(failure.toString().contains(TEST_KEY));
            assertEquals(1, backend.deletes.get());
            backend.assertNoHandlerFailure();
        }
    }

    @Test
    @DisplayName("Token request nesleduje redirect; chybový cleanup zachová pôvodnú chybu")
    void doesNotFollowRedirectAndPreservesCleanupFailure() throws Exception {
        try (ContractBackend backend = new ContractBackend()) {
            backend.tokenMode = TokenMode.REDIRECT;
            backend.rejectDelete = true;
            ShopApi api = new ShopApi(backend.baseUrl(), TEST_KEY, 3);
            AssertionError failure = assertThrows(AssertionError.class, api::createFixture);
            assertAll(
                () -> assertTrue(failure.getMessage().contains("302")),
                () -> assertEquals(0, backend.redirectVisits.get()),
                () -> assertEquals(1, backend.deletes.get()),
                () -> assertEquals(1, failure.getSuppressed().length));
            backend.assertNoHandlerFailure();
        }
    }

    @Test
    @DisplayName("Odpoveď s cenou ako text sa odmietne; cleanup sa vykoná aj po assertion")
    void rejectsStringMoneyAndStillCleans() throws Exception {
        try (ContractBackend backend = new ContractBackend()) {
            backend.stringMoney = true;
            ShopApi api = new ShopApi(backend.baseUrl(), TEST_KEY, 3);
            AssertionError failure = assertThrows(AssertionError.class, () -> {
                try (Fixture fixture = api.createFixture()) {
                    fixture.api().createOrder(OrderRequest.reference(EMAIL, "Žilina – skúška"), KEY, 201);
                }
            });
            assertTrue(failure.getMessage().contains("total_cents"));
            assertEquals(1, backend.deletes.get());
            backend.assertNoHandlerFailure();
        }
    }

    @Test
    @DisplayName("Stratená odpoveď na POST nevytvorí automatický druhý pokus")
    void neverAutomaticallyRetriesAnUnansweredPost() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/index.php", exchange -> {
            posts.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.close(); // Požiadavka došla; odpoveď sa úmyselne stratí.
        });
        server.start();
        try {
            ShopApi api = new ShopApi("http://127.0.0.1:" + server.getAddress().getPort() + "/", TEST_KEY, 2);
            AssertionError failure = assertThrows(AssertionError.class, api::createFixture);
            assertEquals(1, posts.get(), "Druhý POST by mohol vytvoriť ďalší neznámy workspace.");
            assertTrue(failure.getMessage().contains("neopakoval automaticky"));
        } finally {
            server.stop(0);
        }
    }

    enum TokenMode { SUCCESS, UNAUTHORIZED, MALFORMED, REDIRECT }

    private static final class ContractBackend implements AutoCloseable {
        private final HttpServer server;
        private final List<Throwable> handlerFailures = new CopyOnWriteArrayList<>();
        private final AtomicInteger deletes = new AtomicInteger();
        private final AtomicInteger redirectVisits = new AtomicInteger();
        private TokenMode tokenMode = TokenMode.SUCCESS;
        private boolean rejectDelete;
        private boolean stringMoney;

        ContractBackend() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/shop/api/index.php", this::handle);
            server.createContext("/unexpected-redirect", exchange -> {
                redirectVisits.incrementAndGet();
                send(exchange, 500, "{\"error\":{\"code\":\"UNEXPECTED_REDIRECT\"}}");
            });
            server.start();
        }

        String baseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/shop/"; }

        private void handle(HttpExchange exchange) throws IOException {
            try {
                assertEquals("/shop/api/index.php", exchange.getRequestURI().getPath());
                String query = exchange.getRequestURI().getRawQuery();
                assertTrue(query != null && query.startsWith("route="));
                String route = URLDecoder.decode(query.substring("route=".length()), StandardCharsets.UTF_8);
                String method = exchange.getRequestMethod();
                String key = exchange.getRequestHeaders().getFirst("X-Test-Key");
                String bearer = exchange.getRequestHeaders().getFirst("Authorization");
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (method.equals("POST")) {
                    assertTrue(exchange.getRequestHeaders().getFirst("Content-Type").startsWith("application/json"));
                }
                if (route.startsWith("/testing/fixtures")) {
                    assertEquals(TEST_KEY, key);
                    assertEquals(null, bearer);
                } else {
                    assertEquals(null, key, "Administrátorský test kľúč nesmie sprevádzať bežné API volania.");
                }
                if (route.equals("/health") && method.equals("GET")) {
                    send(exchange, 200, "{\"data\":{\"status\":\"ok\",\"application\":\"TestLab Shop\",\"version\":\"1.0.0\"},\"meta\":{}}");
                } else if (route.equals("/testing/fixtures") && method.equals("POST")) {
                    assertEquals("{}", body);
                    send(exchange, 201, "{\"data\":{\"workspace_code\":\"" + WORKSPACE + "\",\"email\":\"" + EMAIL
                        + "\",\"password\":\"" + PASSWORD + "\"},\"meta\":{}}");
                } else if (route.equals("/auth/token") && method.equals("POST")) {
                    assertEquals(null, bearer);
                    JsonObject credentials = JsonParser.parseString(body).getAsJsonObject();
                    assertEquals(EMAIL, credentials.get("email").getAsString());
                    assertEquals(PASSWORD, credentials.get("password").getAsString());
                    switch (tokenMode) {
                        case SUCCESS -> send(exchange, 201, "{\"data\":{\"token\":\"" + TOKEN
                            + "\",\"token_type\":\"Bearer\",\"expires_at\":\"2099-01-01T00:00:00Z\"},\"meta\":{}}");
                        case UNAUTHORIZED -> send(exchange, 401, "{\"error\":{\"code\":\"INVALID_CREDENTIALS\",\"message\":\"" + PASSWORD + "\"}}");
                        case MALFORMED -> send(exchange, 201, "{\"data\":{\"token\":null,\"password\":\"" + PASSWORD + "\"}}");
                        case REDIRECT -> {
                            exchange.getResponseHeaders().set("Location", baseUrl().replace("/shop/", "/unexpected-redirect"));
                            send(exchange, 302, "{}");
                        }
                    }
                } else if (route.equals("/testing/fixtures/" + WORKSPACE) && method.equals("DELETE")) {
                    deletes.incrementAndGet();
                    if (rejectDelete) send(exchange, 500, "{\"error\":{\"code\":\"INTERNAL_ERROR\"}}");
                    else send(exchange, 200, "{\"data\":{\"workspace_code\":\"" + WORKSPACE + "\",\"deleted\":true},\"meta\":{}}");
                } else {
                    assertEquals("Bearer " + TOKEN, bearer);
                    if (route.equals("/auth/me") && method.equals("GET")) {
                        send(exchange, 200, "{\"data\":{\"user\":{\"workspace_code\":\"" + WORKSPACE
                            + "\",\"email\":\"" + EMAIL + "\"}},\"meta\":{}}");
                    } else if (route.equals("/products") && method.equals("GET")) {
                        send(exchange, 200, "{\"data\":{\"products\":[{\"sku\":\"KB-001\",\"name\":\"Mechanická klávesnica\",\"price_cents\":3490,\"stock\":100}]},\"meta\":{}}");
                    } else if (route.equals("/orders") && method.equals("POST")) {
                        assertEquals(KEY, exchange.getRequestHeaders().getFirst("Idempotency-Key"));
                        JsonObject order = JsonParser.parseString(body).getAsJsonObject();
                        assertEquals("courier", order.get("delivery_method").getAsString());
                        assertEquals("STUDENT10", order.get("coupon_code").getAsString());
                        assertEquals("8563", order.get("expected_total_cents").getAsString());
                        assertTrue(order.get("expected_total_cents").getAsJsonPrimitive().isNumber());
                        assertTrue(order.get("accept_terms").getAsBoolean());
                        assertEquals("Žilina", order.getAsJsonObject("customer").get("city").getAsString());
                        assertEquals("01001", order.getAsJsonObject("customer").get("postal_code").getAsString());
                        assertEquals("Žilina – skúška", order.get("note").getAsString());
                        send(exchange, 201, orderResponse(stringMoney));
                    } else throw new AssertionError("Neočakávaná testovacia HTTP cesta/metóda.");
                }
            } catch (Throwable failure) {
                handlerFailures.add(failure);
                send(exchange, 500, "{\"error\":{\"code\":\"OFFLINE_CONTRACT_FAILURE\"}}");
            } finally {
                exchange.close();
            }
        }

        void assertNoHandlerFailure() {
            if (!handlerFailures.isEmpty()) throw new AssertionError("HTTP stub odmietol kontrakt klienta.", handlerFailures.getFirst());
        }

        @Override public void close() { server.stop(0); }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String orderResponse(boolean stringMoney) {
        return """
            {"data":{"id":"%s","order_number":"TL-OFFLINE","status":"created","currency":"EUR",
              "workspace_id":1,"user_id":2,"subtotal_cents":8970,"discount_cents":897,"shipping_cents":490,
              "total_cents":%s,"coupon_code":"STUDENT10","delivery_method":"courier",
              "customer_name":"Testovací Študent","customer_email":"%s","address_line":"Testovacia 12",
              "city":"Žilina","postal_code":"01001","note":"Žilina – skúška",
              "items":[{"sku":"KB-001","name":"Mechanická klávesnica","unit_price_cents":3490,"quantity":2,"line_total_cents":6980},
                       {"sku":"MS-001","name":"Bezdrôtová myš","unit_price_cents":1990,"quantity":1,"line_total_cents":1990}]},
             "meta":{"replayed":false}}
            """.formatted(UUID, stringMoney ? "\"8563\"" : "8563", EMAIL);
    }
}
