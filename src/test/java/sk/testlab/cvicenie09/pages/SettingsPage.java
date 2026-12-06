package sk.testlab.cvicenie09.pages;

import io.appium.java_client.android.AndroidDriver;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;

public final class SettingsPage extends BasePage {
    public SettingsPage(AndroidDriver driver, Duration timeout) {
        super(driver, timeout);
    }

    public static SettingsPage open(AndroidDriver driver, Duration timeout) {
        SettingsPage page = new SettingsPage(driver, timeout);
        page.hideKeyboardIfShown();
        // Po počiatočnej chybe pripojenia čakáme iba na odkrytie toolbaru.
        // Úspešné načítanie katalógu nie je podmienkou opravy adresy servera.
        page.click(id("settings_button"));
        return page.awaitReady();
    }

    public SettingsPage awaitReady() {
        awaitTitle("Server", false);
        waitForIdle(false);
        inContent(id("server_url"));
        return this;
    }

    public String configuredUrl() {
        awaitReady();
        return inContent(id("server_url")).getText().trim();
    }

    /** Overí /health zo zariadenia, uloží koreň webu a otvorí katalóg. */
    public CatalogPage configureBackend(String backendUrl) {
        String desired = canonicalRoot(backendUrl);
        String previous = canonicalRoot(configuredUrl());
        boolean changed = !previous.equals(desired);
        if (changed && !SIGNED_OUT_TEXT.equals(currentUserText())) {
            throw new IllegalStateException("Pred zmenou backendu sa odhláste cez Účet. "
                + "Samotná zmena servera by nezrušila token na pôvodnom serveri.");
        }
        typeInContent(id("server_url"), desired);
        hideKeyboardIfShown();
        testConnection();
        clickInContent(id("server_save"));
        if (changed) {
            awaitTitle("Produkty", true);
        } else {
            // SettingsActivity pri nezmenenej URL zobrazí toast a zostane otvorená.
            click(id("nav_catalog"));
        }
        return new CatalogPage(driver, timeout).awaitReady();
    }

    public String testConnection() {
        hideKeyboardIfShown();
        clickInContent(id("server_test"));
        waitForIdle(true);
        // Text výsledku je pod tlačidlom a na menšom displeji môže byť mimo výrezu.
        inContent(id("server_status"));
        wait.withMessage("Zariadenie nepotvrdilo spojenie s backendom TestLab Shop.").until(d -> {
            if (displayed(id("loading_overlay")).isPresent()) return false;
            failOnApplicationError();
            return displayed(id("server_status")).map(e -> !e.getText().isBlank()).orElse(false);
        });
        String result = inContent(id("server_status")).getText().trim();
        if (!result.startsWith("Spojenie OK · TestLab Shop ")) {
            throw new AssertionError("Backend nevrátil identifikáciu aplikácie TestLab Shop.");
        }
        return result;
    }

    private static String canonicalRoot(String input) {
        if (input == null) throw new IllegalArgumentException("Chýba backend URL.");
        URI uri = URI.create(input.trim()).normalize();
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https")) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() < -1 || uri.getPort() > 65535) {
            throw new IllegalArgumentException("Backend URL musí byť HTTP(S) koreň aplikácie bez prihlasovacích údajov, query a fragmentu.");
        }
        String path = uri.getRawPath() == null ? "/" : uri.getRawPath();
        if (path.endsWith("/api/index.php")) path = path.substring(0, path.length() - "api/index.php".length());
        if (!path.endsWith("/")) path += "/";
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
        int port = uri.getPort();
        String authority = host + ((port == -1 || (scheme.equals("http") && port == 80)
            || (scheme.equals("https") && port == 443)) ? "" : ":" + port);
        return URI.create(scheme + "://" + authority + path).toASCIIString();
    }
}
