package sk.testlab.cvicenie09.pages;

import io.appium.java_client.AppiumBy;
import io.appium.java_client.android.AndroidDriver;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import org.openqa.selenium.By;

public final class CatalogPage extends BasePage {
    public CatalogPage(AndroidDriver driver, Duration timeout) {
        super(driver, timeout);
        // Bez sieťového čakania v konštruktore: aj nesprávny default backend
        // musí umožniť otvorenie nastavení cez toolbar.
    }

    public CatalogPage awaitReady() {
        awaitTitle("Produkty", true);
        waitForIdle(true);
        inContent(id("catalog_ready"));
        wait.withMessage("Katalóg nemá dokončený výsledok načítania.").until(d -> {
            failOnApplicationError();
            return displayed(id("loading_overlay")).isEmpty()
                && displayed(id("catalog_ready")).map(e -> !e.getText().isBlank()).orElse(false);
        });
        return this;
    }

    public SettingsPage openSettings() {
        return SettingsPage.open(driver, timeout);
    }

    public LoginPage openAccount() {
        return LoginPage.open(driver, timeout);
    }

    public CatalogPage search(String query) {
        Objects.requireNonNull(query, "query");
        if (query.length() > 100) throw new IllegalArgumentException("Vyhľadávanie môže mať najviac 100 znakov.");
        awaitReady();
        typeInContent(id("search_input"), query);
        hideKeyboardIfShown();
        clickInContent(id("search_submit"));
        return awaitReady();
    }

    public String resultSummary() {
        awaitReady();
        return inContent(id("catalog_ready")).getText().trim();
    }

    public String productPriceText(String sku) {
        waitForIdle(true);
        return inContent(id("product_price_" + suffix(sku))).getText();
    }

    public int productPriceCents(String sku) {
        return parseEuroCents(productPriceText(sku));
    }

    /** Názov nemá vlastné ID; presný text hľadáme v karte identifikovanej SKU. */
    public boolean productCardContainsText(String sku, String expectedText) {
        Objects.requireNonNull(expectedText, "expectedText");
        if (expectedText.isBlank() || expectedText.length() > 250
                || expectedText.indexOf('\n') >= 0 || expectedText.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Očakávaný produktový text musí byť krátky neprázdny riadok.");
        }
        waitForIdle(true);
        String cardId = APP_PACKAGE + ":id/product_card_" + suffix(sku);
        String escaped = expectedText.replace("\\", "\\\\").replace("\"", "\\\"");
        By label = AppiumBy.androidUIAutomator("new UiSelector().resourceId(\"" + cardId
            + "\").childSelector(new UiSelector().className(\"android.widget.TextView\").text(\""
            + escaped + "\"))");
        return findInContent(label).isPresent();
    }

    /** Žiadny double, odstraňovanie ľubovoľných znakov ani odhad ceny z číslic. */
    public static int parseEuroCents(String displayedPrice) {
        if (displayedPrice == null || displayedPrice.length() > 100) {
            throw new IllegalArgumentException("Chýba platná cena v EUR.");
        }
        String normalized = displayedPrice.replace('\u00a0', ' ').replace('\u202f', ' ').trim();
        if (!normalized.matches("(?:0|[1-9][0-9]*|[1-9][0-9]{0,2}(?: [0-9]{3})+),[0-9]{2} ?€")) {
            throw new IllegalArgumentException("Cena nemá očakávaný slovenský formát, napríklad 34,90 €: "
                + displayedPrice);
        }
        String decimal = normalized.replace("€", "").replace(" ", "").replace(',', '.');
        return new BigDecimal(decimal).movePointRight(2).intValueExact();
    }

    private static String suffix(String sku) {
        if (sku == null || !sku.matches("[A-Z][A-Z0-9]{0,11}-[0-9]{3}")) {
            throw new IllegalArgumentException("SKU musí mať formát napríklad KB-001.");
        }
        return sku.toLowerCase(Locale.ROOT).replace('-', '_');
    }
}
