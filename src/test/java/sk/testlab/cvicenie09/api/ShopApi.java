package sk.testlab.cvicenie09.api;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.restassured.RestAssured;
import io.restassured.config.HttpClientConfig;
import io.restassured.config.RedirectConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.http.Method;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.apache.http.impl.client.DefaultHttpClient;
import org.apache.http.impl.client.DefaultHttpRequestRetryHandler;

/**
 * REST Assured klient pre pôvodný PHP kontrakt. Každá požiadavka má vlastnú
 * konfiguráciu, timeouty a HTTP klienta. Nemení RestAssured.baseURI ani iné
 * globálne nastavenia. Nepoužíva automatické opakovanie požiadaviek ani redirecty.
 */
public final class ShopApi {
    private static final Gson JSON = new GsonBuilder()
        .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create();
    private static final String WORKSPACE_PATTERN = "run-[a-f0-9]{24}";
    private static final String UUID_PATTERN =
        "[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}";
    private final String endpoint;
    private final String testKey;
    private final String bearerToken;
    private final int timeoutMillis;
    private final Consumer<String> registerSecret;
    private final Set<String> ownedFixtures = ConcurrentHashMap.newKeySet();

    public ShopApi(String apiBaseUrl, String apiTestKey, int httpTimeoutSeconds) {
        this(apiBaseUrl, apiTestKey, httpTimeoutSeconds, ignored -> {});
    }

    public ShopApi(String apiBaseUrl, String apiTestKey, int httpTimeoutSeconds,
                   Consumer<String> registerSecret) {
        this(apiEndpoint(apiBaseUrl), apiTestKey, null,
            checkedTimeout(httpTimeoutSeconds), registerSecret);
    }

    private ShopApi(String endpoint, String testKey, String bearerToken,
                    int timeoutMillis, Consumer<String> registerSecret) {
        if (testKey == null || testKey.length() < 32 || testKey.contains("\r") || testKey.contains("\n")) {
            throw new IllegalArgumentException("api.test.key (premenná TEST_API_KEY) musí obsahovať aspoň 32 znakov a nesmie obsahovať nový riadok.");
        }
        this.endpoint = endpoint;
        this.testKey = testKey;
        this.bearerToken = bearerToken;
        this.timeoutMillis = timeoutMillis;
        this.registerSecret = Objects.requireNonNull(registerSecret);
        registerSecret.accept(testKey);
        if (bearerToken != null) registerSecret.accept(bearerToken);
    }

    /** SELECT 1 na backende: dostupnosť PHP a DB spojenia, nie dôkaz prítomnosti seed dát. */
    public void health() {
        RawResponse response = exchange(Method.GET, "/health", null, false, null);
        expectStatus(response, 200, "GET /health");
        JsonObject data = data(response, "GET /health");
        require("ok".equals(string(data, "status", false)), "GET /health: status nie je ok.");
        require("TestLab Shop".equals(string(data, "application", false)),
            "GET /health: URL neidentifikuje aplikáciu TestLab Shop. Skontrolujte API_BASE_URL.");
    }

    /**
     * Vytvorí a autentifikuje jeden izolovaný priestor. Ak autentifikácia alebo
     * následná validácia zlyhá, pokúsi sa odstrániť už vytvorený vlastný priestor.
     * Pri strate odpovede POST sa volanie neopakuje; server mohol priestor vytvoriť.
     */
    public Fixture createFixture() {
        RawResponse response = exchange(Method.POST, "/testing/fixtures", "{}", true, null);
        expectStatus(response, 201, "POST /testing/fixtures");
        JsonObject data = data(response, "POST /testing/fixtures");
        String workspace = string(data, "workspace_code", false);
        require(workspace.matches(WORKSPACE_PATTERN),
            "Fixture odpoveď nemá platné workspace_code. Neznámy priestor sa nesmie naslepo odstrániť.");
        require(ownedFixtures.add(workspace), "Server vrátil už vlastnené workspace_code; očakáva sa nový priestor.");
        try {
            String email = string(data, "email", false);
            String password = string(data, "password", false);
            registerSecret.accept(password);
            require(email.equals(workspace + "@example.test"),
                "Fixture e-mail nezodpovedá práve vytvorenému pracovnému priestoru.");
            ShopApi authenticated = authenticate(email, password);
            JsonObject me = authenticated.currentUser();
            require(workspace.equals(string(me, "workspace_code", false)),
                "Token patrí inému pracovnému priestoru než vytvorená fixture.");
            require(email.equals(string(me, "email", false)),
                "Token patrí inému účtu než vytvorená fixture.");
            return new Fixture(this, workspace, email, password, authenticated);
        } catch (RuntimeException | AssertionError failure) {
            try {
                deleteOwnedFixture(workspace);
            } catch (RuntimeException | AssertionError cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private ShopApi authenticate(String email, String password) {
        // Požiadavka má vlastný nový klient; neprenáša session cookies iného účtu.
        RawResponse response = exchange(Method.POST, "/auth/token",
            JSON.toJson(Map.of("email", email, "password", password)), false, null);
        expectStatus(response, 201, "POST /auth/token");
        JsonObject data = data(response, "POST /auth/token");
        String token = string(data, "token", false);
        registerSecret.accept(token);
        require(token.matches("[a-f0-9]{64}"), "POST /auth/token: token nemá očakávaný formát.");
        require("Bearer".equals(string(data, "token_type", false)), "POST /auth/token: chýba token_type Bearer.");
        try {
            Instant.parse(string(data, "expires_at", false));
        } catch (DateTimeParseException invalidTime) {
            throw new AssertionError("POST /auth/token: expires_at nie je platný UTC čas.");
        }
        return new ShopApi(endpoint, testKey, token, timeoutMillis, registerSecret);
    }

    private JsonObject currentUser() {
        RawResponse response = exchange(Method.GET, "/auth/me", null, false, null);
        expectStatus(response, 200, "GET /auth/me");
        return object(data(response, "GET /auth/me"), "user");
    }

    /** Zoznam rešpektuje bearer token, teda sklad konkrétnej fixture. */
    public List<ProductSnapshot> products() {
        requireAuthenticated();
        RawResponse response = exchange(Method.GET, "/products", null, false, null);
        expectStatus(response, 200, "GET /products");
        JsonArray rows = array(data(response, "GET /products"), "products");
        List<ProductSnapshot> products = new ArrayList<>();
        Set<String> skus = new HashSet<>();
        for (JsonElement row : rows) {
            JsonObject item = asObject(row, "products[]");
            String sku = string(item, "sku", false);
            require(skus.add(sku), "GET /products: duplicitné SKU v odpovedi.");
            products.add(new ProductSnapshot(sku, string(item, "name", false),
                integer(item, "price_cents", 0), intValue(item, "stock", 0)));
        }
        return List.copyOf(products);
    }

    public ProductSnapshot product(String sku) {
        Objects.requireNonNull(sku);
        return products().stream().filter(product -> product.sku().equals(sku)).findFirst()
            .orElseThrow(() -> new AssertionError("Očakávaný produkt sa nenachádza v sklade fixture."));
    }

    public OrderSnapshot order(String uuid) {
        requireAuthenticated();
        checkUuid(uuid);
        RawResponse response = exchange(Method.GET, "/orders/" + uuid, null, false, null);
        expectStatus(response, 200, "GET /orders/{uuid}");
        OrderSnapshot order = orderSnapshot(data(response, "GET /orders/{uuid}"));
        require(uuid.equals(order.id()), "GET /orders/{uuid}: backend vrátil iné UUID.");
        return order;
    }

    public OrderPage orders() {
        requireAuthenticated();
        RawResponse response = exchange(Method.GET, "/orders", null, false, null);
        expectStatus(response, 200, "GET /orders");
        JsonObject data = data(response, "GET /orders");
        List<OrderPage.Summary> orders = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonElement element : array(data, "orders")) {
            JsonObject row = asObject(element, "orders[]");
            String id = string(row, "id", false);
            require(id.matches(UUID_PATTERN), "GET /orders: neplatné UUID v súhrne.");
            require(ids.add(id), "GET /orders: duplicitná objednávka na jednej strane.");
            orders.add(new OrderPage.Summary(id, string(row, "order_number", false),
                string(row, "status", false), string(row, "currency", false),
                integer(row, "total_cents", 0)));
        }
        return new OrderPage(orders, intValue(data, "page", 1), intValue(data, "page_size", 1),
            intValue(data, "total", 0));
    }

    public OrderResult createOrder(OrderRequest request, String idempotencyKey, int expectedHttpStatus) {
        requireAuthenticated();
        if (expectedHttpStatus != 201 && expectedHttpStatus != 200) {
            throw new IllegalArgumentException("Vytvorenie očakáva 201; idempotentné opakovanie 200.");
        }
        checkKey(idempotencyKey);
        RawResponse response = exchange(Method.POST, "/orders", JSON.toJson(Objects.requireNonNull(request)),
            false, idempotencyKey);
        expectStatus(response, expectedHttpStatus, "POST /orders");
        JsonObject root = jsonObject(response, "POST /orders");
        boolean replayed = bool(object(root, "meta"), "replayed");
        require(replayed == (expectedHttpStatus == 200), "POST /orders: meta.replayed nezodpovedá HTTP statusu.");
        return new OrderResult(response.status(), replayed, orderSnapshot(object(root, "data")));
    }

    public void expectIdempotencyConflict(OrderRequest changedRequest, String idempotencyKey) {
        requireAuthenticated();
        checkKey(idempotencyKey);
        RawResponse response = exchange(Method.POST, "/orders",
            JSON.toJson(Objects.requireNonNull(changedRequest)), false, idempotencyKey);
        expectStatus(response, 409, "POST /orders s už použitým kľúčom a iným telom");
        JsonObject error = object(jsonObject(response, "POST /orders konflikt"), "error");
        require("IDEMPOTENCY_CONFLICT".equals(string(error, "code", false)),
            "POST /orders: očakával sa presne error.code=IDEMPOTENCY_CONFLICT.");
    }

    public OrderSnapshot cancelOrder(String uuid) {
        requireAuthenticated();
        checkUuid(uuid);
        RawResponse response = exchange(Method.POST, "/orders/" + uuid + "/cancel", "{}", false, null);
        expectStatus(response, 200, "POST /orders/{uuid}/cancel");
        OrderSnapshot order = orderSnapshot(data(response, "POST /orders/{uuid}/cancel"));
        require(uuid.equals(order.id()), "Zrušenie objednávky vrátilo iné UUID.");
        require("cancelled".equals(order.status()), "Zrušená objednávka nemá stav cancelled.");
        return order;
    }

    /** Volajú iba Fixture.close a rollback factory; vlastnenie sa overuje aj tu. */
    void deleteOwnedFixture(String workspace) {
        if (workspace == null || !workspace.matches(WORKSPACE_PATTERN) || !ownedFixtures.contains(workspace)) {
            throw new IllegalArgumentException("Cleanup odmietol priestor, ktorý tento klient nevytvoril.");
        }
        try {
            RawResponse response = exchange(Method.DELETE, "/testing/fixtures/" + workspace, null, true, null);
            expectStatus(response, 200, "DELETE vlastnej fixture " + workspace);
            JsonObject data = data(response, "DELETE vlastnej fixture " + workspace);
            require(workspace.equals(string(data, "workspace_code", false)), "Cleanup potvrdil iný pracovný priestor.");
            bool(data, "deleted"); // false je prípustné: server už tento vlastný priestor nemá.
            ownedFixtures.remove(workspace);
        } catch (RuntimeException | AssertionError failure) {
            throw new AssertionError("Cleanup nepotvrdil odstránenie vlastného priestoru " + workspace
                + ". Priestor môže zostať na backende; nemažte ostatné priestory.", failure);
        }
    }

    @SuppressWarnings("deprecation")
    private RawResponse exchange(Method method, String route, String body,
                                 boolean useTestKey, String idempotencyKey) {
        // REST Assured 5 používa Apache HttpClient 4. Factory má vracať AbstractHttpClient.
        DefaultHttpClient client = new DefaultHttpClient();
        client.setHttpRequestRetryHandler(new DefaultHttpRequestRetryHandler(0, false));
        HttpClientConfig http = HttpClientConfig.httpClientConfig()
            .httpClientFactory(() -> client)
            .setParam("http.connection.timeout", timeoutMillis)
            .setParam("http.socket.timeout", timeoutMillis)
            .setParam("http.connection-manager.timeout", (long) timeoutMillis);
        RestAssuredConfig config = RestAssuredConfig.config().httpClient(http)
            .redirect(RedirectConfig.redirectConfig().followRedirects(false));
        try {
            RequestSpecification request = RestAssured.given().noFilters().config(config)
                .accept("application/json").queryParam("route", route);
            if (useTestKey) request.header("X-Test-Key", testKey);
            else if (bearerToken != null) request.header("Authorization", "Bearer " + bearerToken);
            if (idempotencyKey != null) request.header("Idempotency-Key", idempotencyKey);
            if (body != null) request.contentType("application/json; charset=UTF-8").body(body);
            Response response = request.request(method, endpoint);
            // Telo sa celé načíta pred zatvorením spojení; raw response sa nikde neloguje.
            return new RawResponse(response.statusCode(), response.asString(), response.contentType());
        } catch (Exception failure) {
            // Groovy v REST Assured môže prepustiť aj checked IOException bez deklarácie throws.
            Throwable root = failure;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            if (root instanceof InterruptedException) Thread.currentThread().interrupt();
            String suffix = method == Method.POST
                ? " POST sa neopakoval automaticky; stav na serveri môže byť po strate odpovede neistý." : "";
            // Nepreberáme message/cause externej knižnice: môžu obsahovať telo s heslom.
            throw new AssertionError("API " + method + " " + route + " na " + endpoint
                + " zlyhalo pri HTTP prenose (" + root.getClass().getSimpleName()
                + "). Skontrolujte dostupnosť backendu a HTTP timeout." + suffix);
        } finally {
            client.getConnectionManager().shutdown();
        }
    }

    private static void expectStatus(RawResponse response, int expected, String operation) {
        if (response.status() == expected) return;
        String code = safeErrorCode(response.body());
        String hint = "";
        if (operation.contains("/testing/fixtures") && response.status() == 404) {
            hint = " Na izolovanom backende nastavte APP_ENV=testing a ENABLE_TEST_API=true; overte API_BASE_URL.";
        } else if ("TEST_API_FORBIDDEN".equals(code)) {
            hint = " api.test.key v testoch (premenná TEST_API_KEY) musí zodpovedať TEST_API_KEY backendu.";
        } else if (response.status() == 503) {
            hint = " Overte spojenie PHP s MariaDB, schému a seed dát backendu.";
        } else if (response.status() == 429) {
            hint = " Backend obmedzil prihlasovanie; nespúšťajte nekonečné opakovanie testov.";
        } else if (response.status() >= 300 && response.status() < 400) {
            hint = " Použite konečnú URL backendu; presmerovanie s prihlasovacími údajmi je vypnuté.";
        }
        throw new AssertionError(operation + ": očakávaný HTTP " + expected + ", získaný "
            + response.status() + ", error.code=" + code + "." + hint);
    }

    private static String safeErrorCode(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonElement value = root.getAsJsonObject("error").get("code");
            String code = value.getAsString();
            return code.matches("[A-Z0-9_]{1,80}") ? code : "NEZNAMY";
        } catch (RuntimeException invalid) {
            return "NEZNAMY";
        }
    }

    private static JsonObject data(RawResponse response, String operation) {
        return object(jsonObject(response, operation), "data");
    }

    private static JsonObject jsonObject(RawResponse response, String operation) {
        require(response.contentType() != null
                && response.contentType().toLowerCase(Locale.ROOT).startsWith("application/json"),
            operation + ": odpoveď nemá Content-Type application/json; overte koreňovú API URL.");
        try {
            return asObject(JsonParser.parseString(response.body()), "koreň odpovede");
        } catch (JsonParseException | IllegalStateException invalid) {
            throw new AssertionError(operation + ": odpoveď nie je platný JSON objekt. Obsah sa kvôli heslám neloguje.");
        }
    }

    private static OrderSnapshot orderSnapshot(JsonObject order) {
        String id = string(order, "id", false);
        require(id.matches(UUID_PATTERN), "Objednávka nemá platné kanonické UUID.");
        List<OrderItem> items = new ArrayList<>();
        Set<String> skus = new HashSet<>();
        for (JsonElement element : array(order, "items")) {
            JsonObject line = asObject(element, "items[]");
            String sku = string(line, "sku", false);
            require(skus.add(sku), "Objednávka obsahuje duplicitné SKU.");
            items.add(new OrderItem(sku, string(line, "name", false),
                integer(line, "unit_price_cents", 0), intValue(line, "quantity", 1),
                integer(line, "line_total_cents", 0)));
        }
        require(!items.isEmpty(), "Objednávka nemá žiadne položky.");
        return new OrderSnapshot(id, string(order, "order_number", false), string(order, "status", false),
            string(order, "currency", false), intValue(order, "workspace_id", 1), intValue(order, "user_id", 1),
            integer(order, "subtotal_cents", 0), integer(order, "discount_cents", 0),
            integer(order, "shipping_cents", 0), integer(order, "total_cents", 0),
            string(order, "coupon_code", true), string(order, "delivery_method", false),
            string(order, "customer_name", false), string(order, "customer_email", false),
            string(order, "address_line", true), string(order, "city", true),
            string(order, "postal_code", true), string(order, "note", true), items);
    }

    private static JsonObject asObject(JsonElement value, String field) {
        require(value != null && value.isJsonObject(), "API pole " + field + " musí byť JSON objekt.");
        return value.getAsJsonObject();
    }

    private static JsonObject object(JsonObject parent, String field) {
        return asObject(parent.get(field), field);
    }

    private static JsonArray array(JsonObject parent, String field) {
        JsonElement value = parent.get(field);
        require(value != null && value.isJsonArray(), "API pole " + field + " musí byť JSON pole.");
        return value.getAsJsonArray();
    }

    private static String string(JsonObject parent, String field, boolean allowEmpty) {
        JsonElement value = parent.get(field);
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(),
            "API pole " + field + " musí byť text.");
        String text = value.getAsString();
        require(allowEmpty || !text.isBlank(), "API pole " + field + " nesmie byť prázdne.");
        return text;
    }

    private static long integer(JsonObject parent, String field, long minimum) {
        JsonElement value = parent.get(field);
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                && value.getAsString().matches("-?(0|[1-9][0-9]*)"),
            "API pole " + field + " musí byť celé JSON číslo, nie text ani desatinné číslo.");
        try {
            long number = Long.parseLong(value.getAsString());
            require(number >= minimum, "API pole " + field + " je mimo povoleného rozsahu.");
            return number;
        } catch (NumberFormatException invalid) {
            throw new AssertionError("API pole " + field + " je mimo rozsahu long.");
        }
    }

    private static int intValue(JsonObject parent, String field, int minimum) {
        long value = integer(parent, field, minimum);
        require(value <= Integer.MAX_VALUE, "API pole " + field + " je mimo rozsahu int.");
        return (int) value;
    }

    private static boolean bool(JsonObject parent, String field) {
        JsonElement value = parent.get(field);
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean(),
            "API pole " + field + " musí byť boolean.");
        return value.getAsBoolean();
    }

    private void requireAuthenticated() {
        if (bearerToken == null) throw new IllegalStateException("Použite autentifikovaný klient fixture.api().");
    }

    private static void checkUuid(String uuid) {
        if (uuid == null || !uuid.matches(UUID_PATTERN)) throw new IllegalArgumentException("Očakáva sa kanonické UUID objednávky.");
    }

    private static void checkKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{8,128}")) {
            throw new IllegalArgumentException("Idempotency-Key musí mať 8 až 128 povolených znakov.");
        }
    }

    private static int checkedTimeout(int seconds) {
        if (seconds < 1 || seconds > 300) throw new IllegalArgumentException("HTTP timeout musí byť od 1 do 300 sekúnd.");
        return Math.multiplyExact(seconds, 1000);
    }

    private static String apiEndpoint(String baseUrl) {
        try {
            URI base = URI.create(Objects.requireNonNull(baseUrl).trim());
            String scheme = base.getScheme();
            if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) || base.getHost() == null
                    || base.getUserInfo() != null || base.getRawQuery() != null || base.getRawFragment() != null
                    || base.getPort() == 0 || base.getPort() < -1 || base.getPort() > 65535
                    || base.getPath().endsWith(".php")) {
                throw new IllegalArgumentException();
            }
            String root = base.toASCIIString();
            return URI.create(root.endsWith("/") ? root : root + "/").resolve("api/index.php").toASCIIString();
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("API_BASE_URL musí byť HTTP(S) koreň aplikácie bez hesla, query a fragmentu; nie api/index.php.");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @Override public String toString() {
        return "ShopApi[endpoint=" + endpoint + ", authenticated=" + (bearerToken != null)
            + ", testKey=[redacted], token=[redacted]]";
    }

    private record RawResponse(int status, String body, String contentType) {}
}
