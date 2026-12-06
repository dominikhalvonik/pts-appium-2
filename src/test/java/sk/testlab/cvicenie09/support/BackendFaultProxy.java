package sk.testlab.cvicenie09.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Izolovaný HTTP 503 pre históriu objednávok. Nevypína Docker, DB, Wi-Fi ani ostatné zariadenia. */
public final class BackendFaultProxy implements AutoCloseable {
    public static final String FAULT_CODE = "SIMULATED_OUTAGE";
    private static final int MAX_REQUEST_BYTES = 32768;
    private static final Set<String> REQUEST_HEADERS = Set.of("Accept", "Content-Type", "Authorization", "Idempotency-Key");
    private static final List<String> RESPONSE_HEADERS = List.of("Content-Type", "X-Request-Id");
    private final HttpServer server;
    private final HttpClient client;
    private final ExecutorService executor;
    private final URI upstreamEndpoint;
    private final Duration timeout;
    private final AtomicBoolean unavailable = new AtomicBoolean();
    private final AtomicInteger simulatedFailures = new AtomicInteger();
    private final AtomicInteger forwardedHistoryRequests = new AtomicInteger();

    public BackendFaultProxy(String upstreamRoot, String bindAddress, int port, Duration timeout) throws IOException {
        URI root = URI.create(upstreamRoot);
        if (root.getHost() == null || root.getUserInfo() != null || root.getQuery() != null || root.getFragment() != null
                || !("http".equalsIgnoreCase(root.getScheme()) || "https".equalsIgnoreCase(root.getScheme()))
                || !upstreamRoot.endsWith("/")) {
            throw new IllegalArgumentException("Upstream proxy musí byť koreňová HTTP(S) URL končiaca lomkou.");
        }
        upstreamEndpoint = root.resolve("api/index.php");
        this.timeout = timeout;
        try { server = HttpServer.create(new InetSocketAddress(bindAddress, port), 0); }
        catch (IOException ex) {
            throw new IOException("Nemožno spustiť testovací proxy na " + bindAddress + ":" + port
                + ". Skontrolujte voľný proxy.port a rovnaký port v proxy.device.base.url.", ex);
        }
        client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1).build();
        executor = Executors.newFixedThreadPool(4, Thread.ofPlatform().daemon().name("testlab-proxy-", 0).factory());
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    public void failOrderHistory() { unavailable.set(true); }
    public void restore() { unavailable.set(false); }
    public int simulatedFailures() { return simulatedFailures.get(); }
    public int forwardedHistoryRequests() { return forwardedHistoryRequests.get(); }
    public int port() { return server.getAddress().getPort(); }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            URI incoming = exchange.getRequestURI();
            if (!"/api/index.php".equals(incoming.getRawPath())) {
                error(exchange, 404, "PROXY_NOT_FOUND", "Proxy sprostredkúva iba api/index.php.");
                return;
            }
            String method = exchange.getRequestMethod();
            if (!Set.of("GET", "POST").contains(method)) {
                error(exchange, 405, "PROXY_METHOD_NOT_ALLOWED", "Mobilný proxy podporuje GET a POST.");
                return;
            }
            String route;
            try { route = route(incoming.getRawQuery()); }
            catch (IllegalArgumentException ex) {
                error(exchange, 400, "PROXY_INVALID_ROUTE", "Chýba jednoznačný parameter route.");
                return;
            }
            if (route.startsWith("/testing/")) {
                error(exchange, 403, "PROXY_TEST_API_DISABLED", "Fixtures spravuje Java klient priamo cez backend.");
                return;
            }
            boolean history = method.equals("GET") && route.equals("/orders");
            if (history && unavailable.get()) {
                simulatedFailures.incrementAndGet();
                error(exchange, 503, FAULT_CODE, "História objednávok je dočasne nedostupná. Skúste obnovenie po návrate služby.");
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
            if (body.length > MAX_REQUEST_BYTES) {
                error(exchange, 413, "PROXY_BODY_TOO_LARGE", "Príliš veľké telo požiadavky.");
                return;
            }
            URI target = URI.create(upstreamEndpoint.toASCIIString() + "?" + incoming.getRawQuery());
            HttpRequest.Builder request = HttpRequest.newBuilder(target).timeout(timeout)
                .method(method, body.length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
            for (String name : REQUEST_HEADERS) {
                String value = exchange.getRequestHeaders().getFirst(name);
                if (value != null) request.header(name, value);
            }
            try {
                // Jedno send(), bez vlastného opakovania požiadavky alebo zmeny idempotency kľúča.
                HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                if (history) forwardedHistoryRequests.incrementAndGet();
                for (String name : RESPONSE_HEADERS) response.headers().firstValue(name)
                    .ifPresent(value -> exchange.getResponseHeaders().set(name, value));
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                byte[] responseBody = response.body();
                exchange.sendResponseHeaders(response.statusCode(), responseBody.length == 0 ? -1 : responseBody.length);
                exchange.getResponseBody().write(responseBody);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                error(exchange, 502, "PROXY_INTERRUPTED", "Proxy bol zastavený.");
            } catch (IOException ex) {
                // Skutočný nedostupný upstream musí byť odlíšený od nášho riadeného 503.
                error(exchange, 502, "PROXY_UPSTREAM_UNAVAILABLE", "Proxy sa nevie pripojiť k backendu podľa api.base.url.");
            }
        }
    }

    private static String route(String query) {
        if (query == null) throw new IllegalArgumentException("route");
        String result = null;
        for (String item : query.split("&")) {
            String[] pair = item.split("=", 2);
            if (URLDecoder.decode(pair[0], StandardCharsets.UTF_8).equals("route")) {
                if (result != null || pair.length != 2) throw new IllegalArgumentException("route");
                result = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            }
        }
        if (result == null || !result.startsWith("/") || result.length() > 200) throw new IllegalArgumentException("route");
        return result;
    }

    private static void error(HttpExchange exchange, int status, String code, String message) throws IOException {
        // Všetky hodnoty sú konštanty programu. Neodrážame URL, hlavičky, heslá ani výnimky klientovi.
        String payload = "{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message
            + "\",\"details\":{},\"request_id\":\"exercise09-proxy\"}}";
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override public void close() {
        restore();
        server.stop(0);
        executor.shutdownNow();
        client.shutdownNow();
        client.close();
    }
}
