package sk.testlab.cvicenie09.support;

import io.appium.java_client.android.AndroidDriver;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;
import sk.testlab.cvicenie09.api.Fixture;
import sk.testlab.cvicenie09.api.OrderRequest;
import sk.testlab.cvicenie09.api.OrderSnapshot;
import sk.testlab.cvicenie09.api.ShopApi;
import sk.testlab.cvicenie09.pages.CatalogPage;
import sk.testlab.cvicenie09.pages.LoginPage;

/** Izolovaný serverový fixture vzniká PRED resetom lokálnych dát Android aplikácie. */
public final class MobileTestExtension implements BeforeEachCallback, AfterEachCallback, TestExecutionExceptionHandler {
    private final boolean useFaultProxy;
    private TestConfig config;
    private AndroidDriver driver;
    private CatalogPage catalog;
    private RunArtifacts artifacts;
    private Fixture fixture;
    private OrderSnapshot order;
    private BackendFaultProxy proxy;
    private Throwable failure;

    public MobileTestExtension() { this(false); }
    public MobileTestExtension(boolean useFaultProxy) { this.useFaultProxy = useFaultProxy; }

    @Override public void beforeEach(ExtensionContext context) throws Exception {
        failure = null;
        artifacts = new RunArtifacts(context.getRequiredTestClass().getSimpleName() + "." + context.getRequiredTestMethod().getName());
        try {
            config = TestConfig.load();
            artifacts.configure(config);
            System.out.println("[KROK] Kontrola APK a Appium /status");
            EnvironmentChecks.verify(config);
            System.out.println("[KROK] Vlastný účet a referenčná objednávka cez API");
            ShopApi api = new ShopApi(config.apiBaseUrl(), config.apiTestKey(), config.httpTimeoutSeconds(), artifacts::registerSecret);
            api.health();
            fixture = api.createFixture();
            artifacts.recordWorkspace(fixture.workspaceCode());
            order = fixture.api().createOrder(OrderRequest.reference(fixture.email(), "cvicenie09-" + UUID.randomUUID()),
                UUID.randomUUID().toString(), 201).order();
            artifacts.recordOrder(fixture.workspaceCode(), order);
            System.out.println("[DATA] Workspace: " + fixture.workspaceCode() + "; objednávka UUID: " + order.id());
            String deviceBackend = config.appBaseUrl().toString();
            if (useFaultProxy) {
                proxy = new BackendFaultProxy(config.apiBaseUrl(), config.proxyBindAddress(), config.proxyPort(),
                    Duration.ofSeconds(config.httpTimeoutSeconds()));
                deviceBackend = config.proxyDeviceBaseUrl().toString();
                System.out.println("[KROK] Lokálny proxy v priechodnom režime; zariadenie používa " + deviceBackend);
            }
            System.out.println("[KROK] Nová Android relácia; reset lokálnych dát, API objednávka zostáva na serveri");
            driver = AndroidDriverFactory.create(config);
            catalog = new CatalogPage(driver, config.timeout()).openSettings().configureBackend(deviceBackend);
        } catch (Exception | AssertionError ex) {
            failure = ex;
            artifacts.captureFailure(driver, ex);
            throw ex;
        }
    }

    @Override public void handleTestExecutionException(ExtensionContext context, Throwable throwable) throws Throwable {
        failure = throwable;
        artifacts.captureFailure(driver, throwable);
        throw throwable;
    }

    @Override public void afterEach(ExtensionContext context) throws Exception {
        if (failure == null) failure = context.getExecutionException().orElse(null);
        Exception cleanupFailure = null;
        if (proxy != null) {
            proxy.restore();
            artifacts.recordProxy(proxy);
        }
        if (driver != null) {
            if (failure == null) artifacts.captureSuccess(driver);
            try {
                System.out.println("[KROK] Odhlásenie mobilného účtu");
                LoginPage.open(driver, config.timeout()).logoutIfSignedIn();
            } catch (Exception | AssertionError ex) {
                cleanupFailure = new IllegalStateException("Nepodarilo sa potvrdiť odhlásenie mobilného účtu.", ex);
                artifacts.cleanupWarning(ex);
                if (failure == null) artifacts.captureFailure(driver, ex);
            }
            if (proxy != null) {
                try {
                    System.out.println("[KROK] Obnovenie priamej adresy backendu v aplikácii");
                    new CatalogPage(driver, config.timeout()).openSettings().configureBackend(config.appBaseUrl().toString());
                } catch (Exception | AssertionError ex) {
                    cleanupFailure = collect(cleanupFailure, new IllegalStateException(
                        "Priama adresa backendu sa neobnovila. Pred ručnou prácou nastavte v aplikácii Server na app.base.url.", ex));
                    if (failure == null) artifacts.captureFailure(driver, ex);
                }
            }
            try { driver.quit(); }
            catch (RuntimeException ex) { cleanupFailure = collect(cleanupFailure, ex); }
            finally { driver = null; }
        }
        if (fixture != null) {
            try {
                System.out.println("[KROK] Odstránenie iba vlastného workspace " + fixture.workspaceCode());
                fixture.close();
            } catch (RuntimeException | AssertionError ex) {
                cleanupFailure = collect(cleanupFailure, new IllegalStateException("Cleanup fixture zlyhal: " + fixture.workspaceCode()
                    + ". Tento workspace je uvedený v run.json; odstráňte iba jeho dáta.", ex));
            } finally { fixture = null; }
        }
        if (proxy != null) {
            try { proxy.close(); }
            catch (RuntimeException ex) { cleanupFailure = collect(cleanupFailure, ex); }
            finally { proxy = null; }
        }
        if (artifacts != null) artifacts.finish(failure != null ? "failed" : cleanupFailure == null ? "passed" : "cleanup-failed");
        if (failure != null && cleanupFailure != null) failure.addSuppressed(cleanupFailure);
        if (failure == null && cleanupFailure != null) throw cleanupFailure;
    }

    private Exception collect(Exception previous, Exception next) {
        if (artifacts != null) artifacts.cleanupWarning(next);
        if (previous == null) return next;
        previous.addSuppressed(next);
        return previous;
    }

    public TestConfig config() { return config; }
    public AndroidDriver driver() { return driver; }
    public CatalogPage catalog() { return catalog; }
    public Fixture fixture() { return fixture; }
    public OrderSnapshot order() { return order; }
    public BackendFaultProxy proxy() {
        if (proxy == null) throw new IllegalStateException("Tento scenár nepoužíva proxy.");
        return proxy;
    }
}
