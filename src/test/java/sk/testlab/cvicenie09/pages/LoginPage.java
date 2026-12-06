package sk.testlab.cvicenie09.pages;

import io.appium.java_client.android.AndroidDriver;
import java.time.Duration;
import java.util.Objects;
import org.openqa.selenium.WebDriverException;

public final class LoginPage extends BasePage {
    public LoginPage(AndroidDriver driver, Duration timeout) {
        super(driver, timeout);
    }

    /** Funguje z ľubovoľnej obrazovky aplikácie, aj pri cleanup po zlyhaní. */
    public static LoginPage open(AndroidDriver driver, Duration timeout) {
        LoginPage page = new LoginPage(driver, timeout);
        page.hideKeyboardIfShown();
        page.click(id("nav_account"));
        return page.awaitReady();
    }

    public LoginPage awaitReady() {
        awaitTitle("Účet", false);
        waitForIdle(false);
        wait.withMessage("Obrazovka účtu neobsahuje formulár ani prihlásený účet.").until(d ->
            displayed(id("login_form")).isPresent() || displayed(id("account_panel")).isPresent());
        return this;
    }

    public boolean isSignedIn() {
        awaitReady();
        return displayed(id("account_panel")).isPresent();
    }

    public CatalogPage login(String email, String password) {
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(password, "password");
        if (email.isBlank() || password.isEmpty()) throw new IllegalArgumentException("Vyplňte testovací účet a heslo.");
        awaitReady();
        if (isSignedIn()) throw new IllegalStateException("Pred prihlásením nového účtu sa odhláste.");
        typeInContent(id("login_email"), email);
        hideKeyboardIfShown();
        try {
            typeInContent(id("login_password"), password);
        } catch (WebDriverException error) {
            // Pôvodná výnimka môže obsahovať sendKeys command s heslom.
            // Preto nepripájame jej message ani cause do JUnit/Surefire výstupu.
            throw new AssertionError("Zadanie hesla do natívneho poľa zlyhalo ("
                + error.getClass().getSimpleName() + "). Skontrolujte screenshot a redigovaný page source.");
        }
        hideKeyboardIfShown();
        clickInContent(id("login_submit"));
        // Prihlásenie vykoná /auth/token a /auth/me a následne otvorí MainActivity.
        return new CatalogPage(driver, timeout).awaitReady();
    }

    public LoginPage logoutIfSignedIn() {
        awaitReady();
        hideKeyboardIfShown();
        if (!isSignedIn()) return this;
        clickInContent(id("logout_button"));
        wait.withMessage("Server nepotvrdil odhlásenie aktuálneho účtu.").until(d -> {
            if (displayed(id("loading_overlay")).isPresent()) return false;
            failOnApplicationError();
            return displayed(id("login_form")).isPresent()
                && SIGNED_OUT_TEXT.equals(currentUserText());
        });
        return this;
    }

    public String accountEmail() {
        requireSignedIn();
        return inContent(id("account_email")).getText().trim();
    }

    public String accountWorkspace() {
        requireSignedIn();
        String text = inContent(id("account_workspace")).getText().trim();
        String prefix = "Pracovný priestor: ";
        if (!text.startsWith(prefix)) throw new AssertionError("Účet neobsahuje pracovný priestor.");
        return text.substring(prefix.length()).trim();
    }

    public CatalogPage openCatalog() {
        hideKeyboardIfShown();
        click(id("nav_catalog"));
        return new CatalogPage(driver, timeout).awaitReady();
    }

    private void requireSignedIn() {
        if (!isSignedIn()) throw new IllegalStateException("Na obrazovke nie je prihlásený účet.");
    }
}
