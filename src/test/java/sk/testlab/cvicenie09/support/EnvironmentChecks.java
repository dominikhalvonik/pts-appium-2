package sk.testlab.cvicenie09.support;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Map;
import java.util.zip.ZipFile;
import org.openqa.selenium.json.Json;

public final class EnvironmentChecks {
    private EnvironmentChecks() {}

    public static void verify(TestConfig config) throws IOException, InterruptedException {
        if (!Files.isRegularFile(config.appPath()) || !Files.isReadable(config.appPath())) {
            throw new IllegalArgumentException("APK sa nenašlo: " + config.appPath()
                + ". V Android Studio zostavte debug APK a skopírujte ho do apps/testlab-shop-debug.apk "
                + "alebo nastavte app.path v config/test.local.properties.");
        }
        try (ZipFile apk = new ZipFile(config.appPath().toFile())) {
            if (apk.getEntry("AndroidManifest.xml") == null || apk.getEntry("classes.dex") == null) {
                throw new IllegalArgumentException("app.path neukazuje na Android APK s manifestom a classes.dex.");
            }
        }
        URI statusUrl = config.appiumUrl().resolve("status");
        HttpRequest request = HttpRequest.newBuilder(statusUrl).GET().timeout(Duration.ofSeconds(8)).build();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            HttpResponse<String> response;
            try { response = client.send(request, HttpResponse.BodyHandlers.ofString()); }
            catch (ConnectException ex) {
                throw new IllegalStateException("Appium server nie je dostupný na " + config.appiumUrl()
                    + ". Spustite appium.cmd --address 127.0.0.1 --port 4723 v samostatnom termináli.", ex);
            }
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Appium /status vrátil HTTP " + response.statusCode()
                    + " na " + statusUrl + ". Predvolená Appium URL je http://127.0.0.1:4723/ bez /wd/hub.");
            }
            Object payload = new Json().toType(response.body(), Map.class);
            if (!(payload instanceof Map<?, ?> root) || !(root.get("value") instanceof Map<?, ?> value)
                    || !Boolean.TRUE.equals(value.get("ready"))) {
                throw new IllegalStateException("Adresa Appium nevrátila status ready=true. "
                    + "Nezamieňajte Appium server s PHP backendom.");
            }
        }
    }
}
