package sk.testlab.cvicenie09.support;

import com.google.gson.GsonBuilder;
import io.appium.java_client.android.AndroidDriver;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.openqa.selenium.OutputType;
import sk.testlab.cvicenie09.api.OrderSnapshot;

/** Textové artefakty neobsahujú testovací kľúč, fixture heslo ani API token. */
public final class RunArtifacts {
    private final Path directory;
    private final Map<String, Object> metadata = new LinkedHashMap<>();
    private final ArtifactRedactor redactor = new ArtifactRedactor("");

    public RunArtifacts(String testName) throws IOException {
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now());
        directory = Path.of("target", "artifacts", "run-" + stamp + "-" + UUID.randomUUID()).toAbsolutePath();
        Files.createDirectories(directory);
        metadata.put("test", testName);
        metadata.put("startedAtUtc", Instant.now().toString());
        metadata.put("status", "starting");
        writeMetadata();
        System.out.println("Artefakty: " + directory);
    }

    public void configure(TestConfig config) throws IOException {
        registerSecret(config.apiTestKey());
        metadata.put("appiumUrl", config.appiumUrl().toString());
        metadata.put("deviceUdid", config.deviceUdid());
        metadata.put("apk", config.appPath().toString());
        metadata.put("appBaseUrl", config.appBaseUrl().toString());
        metadata.put("apiBaseUrl", config.apiBaseUrl());
        metadata.put("appPackage", AndroidDriverFactory.APP_PACKAGE);
        writeMetadata();
    }

    public void registerSecret(String value) { redactor.register(value); }

    public void recordWorkspace(String workspaceCode) throws IOException {
        metadata.put("workspaceCode", workspaceCode);
        writeMetadata();
    }

    public void recordOrder(String workspaceCode, OrderSnapshot order) throws IOException {
        metadata.put("workspaceCode", workspaceCode);
        metadata.put("orderId", order.id());
        Files.writeString(directory.resolve("api-order.json"), json(order), StandardCharsets.UTF_8);
        writeMetadata();
    }

    public void recordProxy(BackendFaultProxy proxy) {
        metadata.put("proxySimulatedFailures", proxy.simulatedFailures());
        metadata.put("proxyForwardedHistoryRequests", proxy.forwardedHistoryRequests());
    }

    public void captureSuccess(AndroidDriver driver) {
        attempt("screenshot-success.png", () -> Files.write(directory.resolve("screenshot-success.png"), driver.getScreenshotAs(OutputType.BYTES)));
    }

    public void captureFailure(AndroidDriver driver, Throwable failure) {
        StringWriter stack = new StringWriter();
        failure.printStackTrace(new PrintWriter(stack));
        StringBuilder details = new StringBuilder("Čas UTC: " + Instant.now() + "\n");
        if (driver != null) {
            details.append("Session: ").append(driver.getSessionId()).append('\n');
            try { details.append("Activity: ").append(driver.currentActivity()).append('\n'); }
            catch (RuntimeException ignored) { details.append("Activity: nedostupná\n"); }
            attempt("screenshot-failure.png", () -> Files.write(directory.resolve("screenshot-failure.png"), driver.getScreenshotAs(OutputType.BYTES)));
            attempt("page-source.xml", () -> Files.writeString(directory.resolve("page-source.xml"), redactor.xml(driver.getPageSource()), StandardCharsets.UTF_8));
        } else {
            details.append("Android session nevznikla; príčina môže byť v konfigurácii, APK, Appium alebo príprave API fixture.\n");
        }
        details.append(stack);
        attempt("diagnostics.txt", () -> Files.writeString(directory.resolve("diagnostics.txt"), redactor.text(details.toString()), StandardCharsets.UTF_8));
    }

    public void cleanupWarning(Throwable error) {
        System.err.println("[CLEANUP] " + redactor.text(error.toString()));
        attempt("cleanup.txt", () -> Files.writeString(directory.resolve("cleanup.txt"), Instant.now() + " " + redactor.text(error.toString())
            + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND));
    }

    public void finish(String status) {
        metadata.put("status", status);
        metadata.put("finishedAtUtc", Instant.now().toString());
        attempt("run.json", this::writeMetadata);
    }

    private String json(Object value) { return redactor.text(new GsonBuilder().setPrettyPrinting().create().toJson(value)); }
    private void writeMetadata() throws IOException {
        Files.writeString(directory.resolve("run.json"), json(metadata), StandardCharsets.UTF_8);
    }
    @FunctionalInterface private interface Action { void run() throws Exception; }
    private void attempt(String name, Action action) {
        try { action.run(); }
        catch (Exception ex) { System.err.println("[ARTEFAKT] " + name + " sa nepodarilo uložiť: " + redactor.text(ex.toString())); }
    }
}
