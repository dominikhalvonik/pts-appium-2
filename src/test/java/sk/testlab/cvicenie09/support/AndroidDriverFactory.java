package sk.testlab.cvicenie09.support;

import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.android.options.UiAutomator2Options;
import java.net.MalformedURLException;
import java.time.Duration;

public final class AndroidDriverFactory {
    public static final String APP_PACKAGE = "sk.testlab.shop";
    public static final String APP_ACTIVITY = "sk.testlab.shop.ui.MainActivity";
    private AndroidDriverFactory() {}

    public static AndroidDriver create(TestConfig config) throws MalformedURLException {
        UiAutomator2Options options = new UiAutomator2Options()
            .setUdid(config.deviceUdid())
            .setApp(config.appPath().toString())
            .setAppPackage(APP_PACKAGE)
            .setAppActivity(APP_ACTIVITY)
            .setAppWaitActivity(APP_ACTIVITY)
            // Známym začiatkom je aplikácia bez lokálnej session a košíka.
            // Backend a jeho databázu tieto capabilities neresetujú.
            .setNoReset(false)
            .setFullReset(false)
            .setNewCommandTimeout(Duration.ofSeconds(180))
            .setAdbExecTimeout(Duration.ofSeconds(60))
            .setUiautomator2ServerInstallTimeout(Duration.ofSeconds(120))
            .setUiautomator2ServerLaunchTimeout(Duration.ofSeconds(90));
        AndroidDriver driver = new AndroidDriver(config.appiumUrl().toURL(), options);
        try {
            driver.manage().timeouts().implicitlyWait(Duration.ZERO);
            // Prázdny orders_list má nulovú výšku. Strom potrebujeme aj pre presné
            // čítanie jeho detí; kliknutia v Page Objects stále vyžadujú isDisplayed().
            driver.setSetting("allowInvisibleElements", true);
            driver.setSetting("ignoreUnimportantViews", false);
            return driver;
        } catch (RuntimeException ex) {
            try { driver.quit(); } catch (RuntimeException cleanup) { ex.addSuppressed(cleanup); }
            throw ex;
        }
    }
}
