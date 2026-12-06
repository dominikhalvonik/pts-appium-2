package sk.testlab.cvicenie09.checks;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sk.testlab.cvicenie09.pages.CatalogPage;
import sk.testlab.cvicenie09.support.ArtifactRedactor;
import sk.testlab.cvicenie09.support.TestConfig;

/** Regresie z cvičenia 8: UTF-8, Windows cesty, presné centy a redakcia tajomstiev. */
@Tag("offline")
class SupportChecksTest {
    @TempDir Path temp;

    private Properties defaults() throws IOException { return TestConfig.read(Path.of("config/test.properties")); }

    @Test void systemOverridesEnvironmentAndLocalFilesWithoutRequiringAnApk() throws Exception {
        Properties file = defaults();
        file.setProperty("api.test.key", "file-key");
        Properties system = new Properties();
        system.setProperty("api.test.key", "system-key");
        TestConfig config = TestConfig.from(file, Map.of("TEST_API_KEY", "env-key", "DEVICE_UDID", "emulator-5556"), system, temp);
        assertEquals("system-key", config.apiTestKey());
        assertEquals("emulator-5556", config.deviceUdid());
        assertEquals(temp.resolve("apps/testlab-shop-debug.apk"), config.appPath());
        assertFalse(config.toString().contains("system-key"));
    }

    @Test void acceptsUtf8BomAndPropertiesUnicodeEscapes() throws Exception {
        Path file = temp.resolve("utf8.properties");
        Files.writeString(file, "\uFEFFname=Mechanick\\u00E1 kl\\u00E1vesnica\ncity=Žilina\n", StandardCharsets.UTF_8);
        Properties read = TestConfig.read(file);
        assertEquals("Mechanická klávesnica", read.getProperty("name"));
        assertEquals("Žilina", read.getProperty("city"));
    }

    @Test void invalidUtf8NamesTheAffectedFileInsteadOfSilentlyCorruptingItsValue() throws Exception {
        Path file = temp.resolve("invalid-encoding.properties");
        Files.write(file, new byte[] {'k', '=', (byte) 0xe1, '\n'});
        IOException error = assertThrows(IOException.class, () -> TestConfig.read(file));
        assertTrue(error.getMessage().contains(file.toString()));
        assertTrue(error.getMessage().contains("UTF-8"));
    }

    @Test void rejectsConfusedRootsAndMismatchedProxyPort() throws Exception {
        Properties file = defaults();
        file.setProperty("api.base.url", "http://127.0.0.1:8080/api/index.php?route=/health");
        assertThrows(IllegalArgumentException.class, () -> TestConfig.from(file, Map.of(), new Properties(), temp));
        file.setProperty("api.base.url", "http://127.0.0.1:8080/");
        file.setProperty("proxy.port", "18081");
        assertThrows(IllegalArgumentException.class, () -> TestConfig.from(file, Map.of(), new Properties(), temp));
    }

    @Test void euroParserKeepsCentsExactAndRejectsAnAmbiguousNumber() {
        assertEquals(8563, CatalogPage.parseEuroCents("85,63\u00a0€"));
        assertEquals(123456, CatalogPage.parseEuroCents("1\u202f234,56 €"));
        assertThrows(IllegalArgumentException.class, () -> CatalogPage.parseEuroCents("85.63"));
        assertThrows(IllegalArgumentException.class, () -> CatalogPage.parseEuroCents("-85,63 €"));
    }

    @Test void redactsKnownSecretsAndPasswordFieldsButKeepsTheOrderUuid() {
        ArtifactRedactor redactor = new ArtifactRedactor("test-key-secret");
        redactor.register("fixture-password");
        String uuid = "12345678-1234-1234-1234-123456789abc";
        String xml = "<hierarchy><node password=\"true\" text=\"otherwise-unknown\"/>"
            + "<node text=\"fixture-password test-key-secret " + "a".repeat(64) + " " + uuid + "\"/></hierarchy>";
        String safe = redactor.xml(xml);
        assertFalse(safe.contains("otherwise-unknown"));
        assertFalse(safe.contains("fixture-password"));
        assertFalse(safe.contains("test-key-secret"));
        assertFalse(safe.contains("a".repeat(64)));
        assertTrue(safe.contains(uuid));
    }

    @Test void malformedXmlIsNeverWrittenUnredacted() {
        String safe = new ArtifactRedactor("").xml("<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///never-read'>]><x>&e;</x>");
        assertTrue(safe.contains("redaction-failed"));
        assertFalse(safe.contains("file:///"));
    }
}
