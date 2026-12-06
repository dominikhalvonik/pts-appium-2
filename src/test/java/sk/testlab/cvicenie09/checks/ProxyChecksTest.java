package sk.testlab.cvicenie09.checks;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import sk.testlab.cvicenie09.support.BackendFaultProxy;

/** Reálne HTTP požiadavky na lokálny stub; nepredstierajú beh PHP, MariaDB ani Androidu. */
@Tag("offline")
class ProxyChecksTest {
    record Received(String method, String query, String authorization, String idempotencyKey, String testKey, String body) {}

    @Test void forwardsRequestsSimulatesOnlyHistoryAndRestoresWithoutLeakingTheTestKey() throws Exception {
        List<Received> received = new CopyOnWriteArrayList<>();
        HttpServer upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/shop/api/index.php", exchange -> {
            try (exchange) {
                received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getQuery(),
                    exchange.getRequestHeaders().getFirst("Authorization"), exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                    exchange.getRequestHeaders().getFirst("X-Test-Key"), new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                byte[] body = "{\"data\":{\"status\":\"ok\"},\"meta\":{}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        upstream.start();
        try (HttpClient http = HttpClient.newHttpClient();
             BackendFaultProxy proxy = new BackendFaultProxy("http://127.0.0.1:" + upstream.getAddress().getPort() + "/shop/",
                 "127.0.0.1", 0, Duration.ofSeconds(2))) {
            String endpoint = "http://127.0.0.1:" + proxy.port() + "/api/index.php?route=";
            assertEquals(200, get(http, endpoint + "%2Forders&page=1").statusCode());
            proxy.failOrderHistory();
            HttpResponse<String> blocked = get(http, endpoint + "%2Forders&page=1");
            assertEquals(503, blocked.statusCode());
            assertTrue(blocked.body().contains("SIMULATED_OUTAGE"));
            assertEquals(1, received.size(), "Riadený 503 nesmie zavolať skutočný upstream.");
            assertEquals(200, get(http, endpoint + "%2Forders%2F12345678-1234-1234-1234-123456789abc").statusCode());
            assertEquals(200, get(http, endpoint + "%2Fhealth").statusCode());
            String body = "{\"note\":\"Žilina\"}";
            HttpRequest post = HttpRequest.newBuilder(URI.create(endpoint + "%2Forders")).timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json").header("Authorization", "Bearer fake-token")
                .header("Idempotency-Key", "same-key-123").header("X-Test-Key", "must-never-be-forwarded")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            assertEquals(200, http.send(post, HttpResponse.BodyHandlers.ofString()).statusCode());
            Received actual = received.getLast();
            assertEquals("POST", actual.method());
            assertEquals(body, actual.body());
            assertEquals("Bearer fake-token", actual.authorization());
            assertEquals("same-key-123", actual.idempotencyKey());
            assertNull(actual.testKey());
            assertEquals(403, get(http, endpoint + "%2Ftesting%2Ffixtures").statusCode());
            assertEquals(4, received.size());
            proxy.restore();
            assertEquals(200, get(http, endpoint + "%2Forders").statusCode());
            assertEquals(1, proxy.simulatedFailures());
            assertEquals(2, proxy.forwardedHistoryRequests());
        } finally { upstream.stop(0); }
    }

    @Test void realUpstreamFailureHasADifferentErrorCodeFromTheControlledOutage() throws Exception {
        HttpServer unavailable = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = unavailable.getAddress().getPort();
        unavailable.start();
        unavailable.stop(0);
        try (HttpClient http = HttpClient.newHttpClient();
             BackendFaultProxy proxy = new BackendFaultProxy("http://127.0.0.1:" + port + "/", "127.0.0.1", 0, Duration.ofSeconds(1))) {
            HttpResponse<String> response = get(http, "http://127.0.0.1:" + proxy.port() + "/api/index.php?route=%2Forders");
            assertEquals(502, response.statusCode());
            assertTrue(response.body().contains("PROXY_UPSTREAM_UNAVAILABLE"));
            assertFalse(response.body().contains("SIMULATED_OUTAGE"));
            assertEquals(0, proxy.simulatedFailures());
        }
    }

    @Test void rejectsAmbiguousRoutesAndArbitraryPaths() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient();
             BackendFaultProxy proxy = new BackendFaultProxy("http://127.0.0.1:1/", "127.0.0.1", 0, Duration.ofSeconds(1))) {
            String base = "http://127.0.0.1:" + proxy.port();
            assertEquals(404, get(http, base + "/anything").statusCode());
            assertEquals(400, get(http, base + "/api/index.php?route=/health&route=/orders").statusCode());
        }
    }

    private static HttpResponse<String> get(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).GET().build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
