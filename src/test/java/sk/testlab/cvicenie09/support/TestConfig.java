package sk.testlab.cvicenie09.support;

import java.io.IOException;
import java.io.PushbackReader;
import java.net.URI;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/** -D > premenná prostredia > lokálny súbor > predvolený súbor. Java testy vyžadujú JDK 21. */
public record TestConfig(URI appiumUrl, String deviceUdid, Path appPath, URI appBaseUrl,
                         String apiBaseUrl, String apiTestKey, Duration timeout,
                         int httpTimeoutSeconds, String proxyBindAddress, int proxyPort,
                         URI proxyDeviceBaseUrl) {
    public static TestConfig load() throws IOException {
        Path root = Path.of("").toAbsolutePath().normalize();
        Path defaults = root.resolve("config/test.properties");
        if (!Files.isRegularFile(defaults)) {
            throw new IllegalArgumentException("Chýba config/test.properties. Working directory v IntelliJ "
                + "musí byť koreň TestLabShop-Appium-Backend-Cvicenie09, kde je pom.xml.");
        }
        Properties values = read(defaults);
        Path local = root.resolve("config/test.local.properties");
        if (Files.isRegularFile(local)) values.putAll(read(local));
        return from(values, System.getenv(), System.getProperties(), root);
    }

    public static Properties read(Path path) throws IOException {
        Properties properties = new Properties();
        try (PushbackReader reader = new PushbackReader(Files.newBufferedReader(path, StandardCharsets.UTF_8), 1)) {
            int first = reader.read();
            if (first != -1 && first != '\uFEFF') reader.unread(first);
            properties.load(reader);
        } catch (CharacterCodingException ex) {
            throw new IOException("Konfiguračný súbor nie je platné UTF-8: " + path.toAbsolutePath().normalize()
                + ". V IntelliJ použite File > File Properties > File Encoding > UTF-8 > Convert.", ex);
        }
        return properties;
    }

    public static TestConfig from(Properties files, Map<String, String> env, Properties system, Path root) {
        String apk = value(files, env, system, "app.path", "APK_PATH");
        Path path = Path.of(apk.trim());
        if (!path.isAbsolute()) path = root.resolve(path);
        String key = optionalValue(files, env, system, "api.test.key", "TEST_API_KEY");
        // Offline kontroly nepotrebujú kľúč. Skutočné fixture API ho vyžaduje pred prvou požiadavkou.
        String bind = value(files, env, system, "proxy.bind.address", "PROXY_BIND_ADDRESS").trim();
        if (!bind.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) {
            throw new IllegalArgumentException("proxy.bind.address musí byť IPv4 adresa tohto PC, predvolene 127.0.0.1.");
        }
        for (String part : bind.split("\\.")) {
            if (Integer.parseInt(part) > 255) throw new IllegalArgumentException("Neplatná proxy.bind.address.");
        }
        int proxyPort = integer(value(files, env, system, "proxy.port", "PROXY_PORT"), "proxy.port", 1024, 65535);
        URI proxyUrl = httpRoot(value(files, env, system, "proxy.device.base.url", "PROXY_DEVICE_BASE_URL"), "proxy.device.base.url");
        if (!"http".equalsIgnoreCase(proxyUrl.getScheme()) || proxyUrl.getPort() != proxyPort || !"/".equals(proxyUrl.getPath())) {
            throw new IllegalArgumentException("proxy.device.base.url musí byť http://ADRESA_PC:" + proxyPort
                + "/ (pre Android emulátor použite 10.0.2.2); lokálny proxy nepoužíva TLS ani podadresár.");
        }
        return new TestConfig(
            httpRoot(value(files, env, system, "appium.url", "APPIUM_URL"), "appium.url"),
            value(files, env, system, "device.udid", "DEVICE_UDID").trim(), path.toAbsolutePath().normalize(),
            httpRoot(value(files, env, system, "app.base.url", "APP_BASE_URL"), "app.base.url"),
            httpRoot(value(files, env, system, "api.base.url", "API_BASE_URL"), "api.base.url").toASCIIString(),
            key, Duration.ofSeconds(integer(value(files, env, system, "timeout.seconds", "TIMEOUT_SECONDS"), "timeout.seconds", 1, 300)),
            integer(value(files, env, system, "http.timeout.seconds", "HTTP_TIMEOUT_SECONDS"), "http.timeout.seconds", 1, 120),
            bind, proxyPort, proxyUrl);
    }

    private static String value(Properties files, Map<String, String> env, Properties system, String key, String envName) {
        String value = optionalValue(files, env, system, key, envName);
        if (value.isBlank()) throw new IllegalArgumentException("Chýba nastavenie " + key + ".");
        return value;
    }

    private static String optionalValue(Properties files, Map<String, String> env, Properties system, String key, String envName) {
        String value = system.getProperty(key);
        if (value == null) value = env.get(envName);
        if (value == null) value = files.getProperty(key, "");
        return value;
    }

    private static int integer(String value, String key, int min, int max) {
        try {
            int number = Integer.parseInt(value.trim());
            if (number < min || number > max) throw new NumberFormatException();
            return number;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(key + " musí byť celé číslo v rozsahu " + min + " až " + max + ".");
        }
    }

    private static URI httpRoot(String value, String key) {
        URI uri;
        try { uri = URI.create(value.trim()).normalize(); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("Neplatná URL v " + key + "."); }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https")) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() == 0
                || uri.getPort() < -1 || uri.getPort() > 65535 || uri.getPath().endsWith(".php")) {
            throw new IllegalArgumentException(key + " musí byť koreňová HTTP(S) URL bez hesla, query, fragmentu a api/index.php.");
        }
        return URI.create(uri.toASCIIString() + (uri.toASCIIString().endsWith("/") ? "" : "/"));
    }

    @Override public String toString() {
        return "TestConfig[appiumUrl=" + appiumUrl + ", deviceUdid=" + deviceUdid + ", appPath=" + appPath
            + ", appBaseUrl=" + appBaseUrl + ", apiBaseUrl=" + apiBaseUrl + ", apiTestKey=[redacted]"
            + ", timeout=" + timeout + ", proxyPort=" + proxyPort + "]";
    }
}
