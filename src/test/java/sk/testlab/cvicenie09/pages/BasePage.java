package sk.testlab.cvicenie09.pages;

import io.appium.java_client.AppiumBy;
import io.appium.java_client.android.AndroidDriver;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.openqa.selenium.By;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.Rectangle;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.WebDriverWait;

/** Spoločné natívne operácie. Kliky a scroll nie sú vo wait callbackoch. */
public abstract class BasePage {
    public static final String APP_PACKAGE = "sk.testlab.shop";
    protected static final String SIGNED_OUT_TEXT = "Neprihlásený používateľ";
    private static final int MAX_SCROLLS_PER_DIRECTION = 10;
    protected final AndroidDriver driver;
    protected final Duration timeout;
    protected final WebDriverWait wait;

    protected BasePage(AndroidDriver driver, Duration timeout) {
        this.driver = Objects.requireNonNull(driver, "driver");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.wait = new WebDriverWait(driver, timeout);
        this.wait.pollingEvery(Duration.ofMillis(200));
        this.wait.ignoring(StaleElementReferenceException.class);
    }

    protected static By id(String name) {
        if (!name.matches("[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("Neplatný Android resource-id.");
        }
        return AppiumBy.id(APP_PACKAGE + ":id/" + name);
    }

    protected Optional<WebElement> displayed(By locator) {
        for (WebElement element : driver.findElements(locator)) {
            if (element.isDisplayed()) return Optional.of(element);
        }
        return Optional.empty();
    }

    protected WebElement visible(By locator) {
        return wait.withMessage("Nezobrazil sa natívny prvok: " + locator)
            .until(d -> displayed(locator).orElse(null));
    }

    protected void waitForIdle(boolean checkApplicationError) {
        wait.withMessage("Aplikácia stále spracúva požiadavku.").until(d -> {
            if (displayed(id("loading_overlay")).isPresent()) return false;
            if (checkApplicationError) failOnApplicationError();
            return true;
        });
    }

    protected void awaitTitle(String title, boolean checkApplicationError) {
        wait.withMessage("Neotvorila sa obrazovka: " + title).until(d -> {
            if (checkApplicationError) failOnApplicationError();
            return displayed(id("screen_title")).map(e -> title.equals(e.getText())).orElse(false);
        });
    }

    /** Toolbar a navigáciu možno použiť aj na opravu nesprávneho backend URL. */
    protected void click(By locator) {
        waitForIdle(false);
        WebElement element = wait.withMessage("Natívny prvok nie je klikateľný: " + locator)
            .until(d -> displayed(locator).filter(WebElement::isEnabled).orElse(null));
        element.click();
    }

    protected void clickInContent(By locator) {
        WebElement element = inContent(locator);
        if (!element.isEnabled()) throw new IllegalStateException("Ovládací prvok je vypnutý: " + locator);
        element.click();
    }

    protected void typeInContent(By locator, String value) {
        // Polia sú v hornej časti formulárov. Napríklad po čítaní katalógu
        // netreba pri návrate k vyhľadávaniu prechádzať najskôr všetky produkty.
        WebElement element = inContent(locator, true);
        if (!element.isEnabled()) throw new IllegalStateException("Pole je vypnuté: " + locator);
        element.clear();
        element.sendKeys(value);
    }

    protected String text(By locator) {
        return visible(locator).getText().trim();
    }

    /** Back sa nepoužíva naslepo: mohol by zatvoriť celú obrazovku. */
    protected void hideKeyboardIfShown() {
        if (!driver.isKeyboardShown()) return;
        try {
            driver.hideKeyboard();
        } catch (WebDriverException error) {
            // IME sa mohla zatvoriť medzi kontrolou a hideKeyboard().
            if (driver.isKeyboardShown()) throw error;
        }
        wait.withMessage("Klávesnica zostala otvorená.").until(d -> !driver.isKeyboardShown());
    }

    protected WebElement inContent(By target) {
        return inContent(target, false);
    }

    private WebElement inContent(By target, boolean upFirst) {
        return findInContent(target, upFirst).orElseThrow(() -> new NoSuchElementException(
            "Prvok sa nenašiel ani po ohraničenom posúvaní obsahu: " + target));
    }

    /** Najviac 10 posunov nadol a 10 nahor. Nikdy nekliká na pevné súradnice. */
    protected Optional<WebElement> findInContent(By target) {
        return findInContent(target, false);
    }

    private Optional<WebElement> findInContent(By target, boolean upFirst) {
        waitForIdle(false);
        Optional<WebElement> found = displayed(target);
        if (found.isPresent()) return found;
        for (String direction : upFirst ? List.of("up", "down") : List.of("down", "up")) {
            for (int attempt = 0; attempt < MAX_SCROLLS_PER_DIRECTION; attempt++) {
                boolean more = scrollContent(direction);
                found = displayed(target);
                if (found.isPresent()) return found;
                if (!more) break;
            }
        }
        return Optional.empty();
    }

    private boolean scrollContent(String direction) {
        // FrameLayout obklopuje konkrétny ScrollView. Bounds nezahŕňajú toolbar
        // ani spodné navigačné tlačidlá a čítajú sa nanovo po každom posune.
        Rectangle bounds = visible(id("screen_content")).getRect();
        int inset = Math.max(2, Math.min(bounds.width, bounds.height) / 40);
        int width = bounds.width - 2 * inset;
        int height = bounds.height - 2 * inset;
        if (width <= 0 || height <= 0) throw new IllegalStateException("Obsah nemá použiteľnú plochu na posun.");
        Object result = driver.executeScript("mobile: scrollGesture", Map.of(
            "left", bounds.x + inset, "top", bounds.y + inset,
            "width", width, "height", height, "direction", direction, "percent", 0.75));
        if (!(result instanceof Boolean more)) {
            throw new IllegalStateException("UiAutomator2 nevrátil boolean z mobile: scrollGesture.");
        }
        return more;
    }

    protected void failOnApplicationError() {
        if (displayed(id("error_panel")).isEmpty()) return;
        String code = displayed(id("error_code")).map(WebElement::getText).orElse("UNKNOWN_ERROR");
        String message = displayed(id("error_message")).map(WebElement::getText).orElse("");
        // Tokeny sa neobjavujú v bežnom UI; poistka aj pre nezvyčajnú serverovú chybu.
        message = message.replaceAll("(?i)\\b[a-f0-9]{64}\\b", "[redacted-token]");
        throw new AssertionError("TestLab Shop [" + code + "]: " + message);
    }

    public String screenTitle() {
        return text(id("screen_title"));
    }

    public String currentUserText() {
        return text(id("current_user"));
    }
}
