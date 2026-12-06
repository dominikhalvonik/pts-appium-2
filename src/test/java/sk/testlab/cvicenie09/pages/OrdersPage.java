package sk.testlab.cvicenie09.pages;

import io.appium.java_client.android.AndroidDriver;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;

/** Objednávky otvárame podľa UUID konkrétneho testu, nikdy podľa poradia v zozname. */
public final class OrdersPage extends BasePage {
    public record ErrorSnapshot(String code, String message, boolean loadingVisible,
                                int listEntryCount, String pageSummary) {}

    public OrdersPage(AndroidDriver driver, Duration timeout) {
        super(driver, timeout);
    }

    /** Navigácia nepredpokladá úspech GET /orders: rovnaká metóda slúži aj pre výpadok. */
    public static OrdersPage open(AndroidDriver driver, Duration timeout) {
        OrdersPage page = new OrdersPage(driver, timeout);
        page.hideKeyboardIfShown();
        page.click(id("nav_orders"));
        page.awaitTitle("Objednávky", false);
        return page;
    }

    public OrdersPage awaitReady() {
        awaitTitle("Objednávky", true);
        waitForIdle(true);
        inContent(id("orders_page"));
        wait.withMessage("Zoznam objednávok nemá dokončený výsledok načítania.").until(d -> {
            failOnApplicationError();
            return !loadingVisible() && displayed(id("orders_page"))
                .map(element -> !element.getText().isBlank()).orElse(false);
        });
        return this;
    }

    /** Volajúci následne zvolí awaitReady() alebo awaitError(...). */
    public OrdersPage refresh() {
        awaitTitle("Objednávky", false);
        hideKeyboardIfShown();
        clickInContent(id("orders_refresh"));
        return this;
    }

    public OrderDetailPage openExactOrder(String uuid) {
        Objects.requireNonNull(uuid, "uuid");
        if (!uuid.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) {
            throw new IllegalArgumentException("Objednávku otvárame pomocou UUID, nie čísla TL-…");
        }
        awaitReady();
        typeInContent(id("order_uuid_input"), uuid);
        hideKeyboardIfShown();
        clickInContent(id("open_order"));
        return new OrderDetailPage(driver, timeout).awaitReady();
    }

    /**
     * Očakávanú chybu nesmie spracovať waitForIdle(true), ktorý bežne test ukončí.
     * Snapshot ponecháva jednotlivé kontroly (správa, loader, zoznam) viditeľné v JUnit teste.
     */
    public ErrorSnapshot awaitError(String expectedCode) {
        Objects.requireNonNull(expectedCode, "expectedCode");
        if (!expectedCode.matches("[A-Z][A-Z0-9_]{0,80}")) {
            throw new IllegalArgumentException("Neplatný očakávaný kód chyby aplikácie.");
        }
        awaitTitle("Objednávky", false);
        wait.withMessage("Objednávky neukončili požiadavku očakávanou chybou " + expectedCode + ".")
            .until(d -> {
                if (loadingVisible()) return false;
                if (errorVisible()) return true;
                String summary = hierarchyText("orders_page");
                if (!summary.isBlank()) {
                    throw new AssertionError("Očakávaná chyba " + expectedCode
                        + ", ale aplikácia zobrazila úspešný výsledok: " + summary);
                }
                return false;
            });
        String actualCode = text(id("error_code"));
        if (!expectedCode.equals(actualCode)) {
            throw new AssertionError("Očakávaný kód chyby <" + expectedCode
                + ">, skutočný kód <" + actualCode + ">.");
        }
        String message = text(id("error_message"));
        return new ErrorSnapshot(actualCode, message, loadingVisible(), listEntryCount(), pageSummary());
    }

    public boolean loadingVisible() {
        return displayed(id("loading_overlay")).isPresent();
    }

    public boolean errorVisible() {
        return displayed(id("error_panel")).isPresent();
    }

    /** Pri chybe má tento TextView prázdny text a môže mať nulovú výšku. */
    public String pageSummary() {
        return hierarchyText("orders_page");
    }

    /**
     * Prázdny výsledok úspešného GET obsahuje label, výpadok neobsahuje žiadne dieťa.
     * Factory zapína allowInvisibleElements=true, aby sa neskryli deti mimo viewportu.
     */
    public int listEntryCount() {
        WebElement list = hierarchyElement("orders_list");
        return list.findElements(By.xpath("./*")).size();
    }

    private String hierarchyText(String resourceName) {
        return hierarchyElement(resourceName).getText().trim();
    }

    private WebElement hierarchyElement(String resourceName) {
        // XPath je ukotvený na existujúce jedinečné ID. Používa sa aj pre prázdny,
        // nulovo vysoký TextView/LinearLayout; interakcie naďalej vyžadujú isDisplayed().
        By locator = By.xpath("//*[@resource-id='" + APP_PACKAGE + ":id/" + resourceName + "']");
        List<WebElement> matches = driver.findElements(locator);
        if (matches.size() != 1) {
            throw new AssertionError("Očakávaný jeden natívny prvok " + resourceName + ", nájdené: "
                + matches.size() + ". Overte pôvodné APK a setting allowInvisibleElements=true.");
        }
        return matches.getFirst();
    }
}
