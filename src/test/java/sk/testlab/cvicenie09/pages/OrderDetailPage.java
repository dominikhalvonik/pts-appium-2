package sk.testlab.cvicenie09.pages;

import io.appium.java_client.android.AndroidDriver;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.openqa.selenium.By;
import org.openqa.selenium.Rectangle;
import org.openqa.selenium.WebElement;

/** Číta skutočné hodnoty natívneho detailu. Obchodné očakávania zostávajú v teste. */
public final class OrderDetailPage extends BasePage {
    private static final Pattern UNIT_LABEL = Pattern.compile("([A-Z][A-Z0-9]{0,11}-[0-9]{3}) · (.+) / kus");

    public record ItemSnapshot(String sku, String name, int quantity,
                               int unitPriceCents, int lineTotalCents) {}

    private record NativeLabel(String resourceId, String text) {}

    public OrderDetailPage(AndroidDriver driver, Duration timeout) {
        super(driver, timeout);
    }

    public OrderDetailPage awaitReady() {
        awaitTitle("Detail objednávky", true);
        waitForIdle(true);
        inContent(id("order_id"));
        wait.withMessage("Detail objednávky neobsahuje načítané UUID.").until(d -> {
            failOnApplicationError();
            return displayed(id("loading_overlay")).isEmpty()
                && displayed(id("order_id")).map(element -> !element.getText().isBlank()).orElse(false);
        });
        return this;
    }

    public String orderId() { return readVisibleText("order_id"); }
    public String orderNumber() { return readVisibleText("order_number"); }
    public String status() { return readVisibleText("order_status"); }
    public String customerText() { return readVisibleText("order_customer"); }

    public String customerEmail() {
        String customer = customerText();
        int separator = customer.lastIndexOf('\n');
        if (separator < 0 || customer.substring(separator + 1).isBlank()) {
            throw new AssertionError("Pole order_customer neobsahuje meno a e-mail na samostatných riadkoch.");
        }
        return customer.substring(separator + 1).trim();
    }

    public int subtotalCents() { return CatalogPage.parseEuroCents(readVisibleText("order_subtotal")); }
    public int discountCents() { return CatalogPage.parseEuroCents(readVisibleText("order_discount")); }
    public int shippingCents() { return CatalogPage.parseEuroCents(readVisibleText("order_shipping")); }
    public int totalCents() { return CatalogPage.parseEuroCents(readVisibleText("order_total")); }

    /** Samostatný údaj v centoch umožňuje overiť aj konzistenciu formátovanej ceny. */
    public int rawTotalCents() {
        return parseInteger(readVisibleText("order_total_cents"), "order_total_cents");
    }

    public int itemCount() {
        waitForIdle(true);
        inContent(id("order_items"));
        By cards = By.xpath("//*[@resource-id='" + APP_PACKAGE
            + ":id/order_items']/android.widget.LinearLayout");
        return driver.findElements(cards).size();
    }

    public ItemSnapshot item(String sku) {
        String quantityResource = "order_quantity_" + suffix(sku);
        By quantity = id(quantityResource);
        waitForIdle(true);
        inContent(quantity);
        centerQuantity(quantity);
        // Každý pokus získava nové elementy. Žiadny WebElement neuchovávame medzi scrollmi.
        return wait.withMessage("Nepodarilo sa prečítať kartu položky " + sku + ".").until(d -> {
            failOnApplicationError();
            if (displayed(quantity).isEmpty()) return null;
            return readItemCard(quantityResource);
        });
    }

    private String readVisibleText(String resourceName) {
        waitForIdle(true);
        By locator = id(resourceName);
        inContent(locator);
        return wait.withMessage("Nepodarilo sa prečítať viditeľné pole " + resourceName + ".")
            .until(d -> displayed(locator).map(element -> element.getText().trim()).orElse(null));
    }

    private ItemSnapshot readItemCard(String quantityResource) {
        String quantityId = APP_PACKAGE + ":id/" + quantityResource;
        // Pôvodné APK nemá ID pre názov a ceny položky. Jediný lokálny strukturálny
        // XPath vychádza z jedinečného quantity ID a číta priamych súrodencov.
        // driver-level lookup sa vyhne obmedzeniu limitXPathContextScope pri parent::.
        By labelsLocator = By.xpath("//*[@resource-id='" + quantityId
            + "']/parent::android.widget.LinearLayout/android.widget.TextView");
        List<NativeLabel> labels = new ArrayList<>();
        for (WebElement label : driver.findElements(labelsLocator)) {
            labels.add(new NativeLabel(label.getAttribute("resource-id"), label.getText().trim()));
        }
        if (labels.size() != 5) {
            throw unexpectedCard(quantityResource, labels,
                "Očakáva sa päť priamych TextView: názov, SKU/cena za kus, popis množstva, množstvo a suma.");
        }

        List<NativeLabel> quantities = labels.stream().filter(label -> quantityId.equals(label.resourceId())).toList();
        List<NativeLabel> quantityCaptions = labels.stream().filter(label -> "Počet kusov".equals(label.text())).toList();
        List<NativeLabel> unitLabels = labels.stream().filter(label -> UNIT_LABEL.matcher(label.text()).matches()).toList();
        if (quantities.size() != 1 || quantityCaptions.size() != 1 || unitLabels.size() != 1) {
            throw unexpectedCard(quantityResource, labels, "Nenašlo sa jednoznačné množstvo alebo údaj SKU/cena za kus.");
        }
        NativeLabel quantity = quantities.getFirst();
        NativeLabel unit = unitLabels.getFirst();
        Matcher unitMatch = UNIT_LABEL.matcher(unit.text());
        if (!unitMatch.matches()) throw unexpectedCard(quantityResource, labels, "Neplatný formát jednotkovej ceny.");

        List<NativeLabel> remaining = labels.stream().filter(label -> !label.equals(quantity)
            && !label.equals(unit) && !label.equals(quantityCaptions.getFirst())).toList();
        if (remaining.size() != 2) throw unexpectedCard(quantityResource, labels, "Názov a riadková suma nie sú jednoznačné.");
        NativeLabel linePrice = null;
        NativeLabel name = null;
        for (NativeLabel label : remaining) {
            if (isEuroPrice(label.text())) {
                if (linePrice != null) throw unexpectedCard(quantityResource, labels, "Viac kandidátov na riadkovú sumu.");
                linePrice = label;
            } else {
                if (name != null) throw unexpectedCard(quantityResource, labels, "Chýba jednoznačná riadková suma.");
                name = label;
            }
        }
        if (linePrice == null || name == null) {
            throw unexpectedCard(quantityResource, labels, "Chýba názov alebo riadková suma vo formáte EUR.");
        }
        return new ItemSnapshot(unitMatch.group(1), name.text(),
            parseInteger(quantity.text(), quantityResource),
            CatalogPage.parseEuroCents(unitMatch.group(2)), CatalogPage.parseEuroCents(linePrice.text()));
    }

    /** O kotvu sa opierame viditeľne; nastavenie XML stromu neslúži na kliky mimo obrazovky. */
    private void centerQuantity(By quantity) {
        for (int attempt = 0; attempt < 3; attempt++) {
            Rectangle content = visible(id("screen_content")).getRect();
            Rectangle anchor = visible(quantity).getRect();
            double delta = anchor.y + anchor.height / 2.0 - (content.y + content.height * 0.6);
            if (Math.abs(delta) <= Math.max(16, content.height * 0.08)) return;
            int inset = Math.max(2, Math.min(content.width, content.height) / 40);
            int width = content.width - 2 * inset;
            int height = content.height - 2 * inset;
            if (width <= 0 || height <= 0) throw new IllegalStateException("Obsah nemá plochu na posun položky.");
            double percent = Math.max(0.1, Math.min(0.6, Math.abs(delta) / height));
            Object result = driver.executeScript("mobile: scrollGesture", Map.of(
                "left", content.x + inset, "top", content.y + inset, "width", width, "height", height,
                "direction", delta > 0 ? "down" : "up", "percent", percent));
            if (!(result instanceof Boolean more)) {
                throw new IllegalStateException("UiAutomator2 nevrátil boolean z mobile: scrollGesture.");
            }
            if (!more) break;
        }
        visible(quantity);
    }

    private static boolean isEuroPrice(String value) {
        try {
            CatalogPage.parseEuroCents(value);
            return true;
        } catch (IllegalArgumentException | ArithmeticException ignored) {
            return false;
        }
    }

    private static int parseInteger(String value, String field) {
        if (!value.matches("-?(?:0|[1-9][0-9]*)")) {
            throw new AssertionError("Natívne pole " + field + " neobsahuje celé číslo: " + value);
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException error) {
            throw new AssertionError("Natívne pole " + field + " obsahuje číslo mimo rozsahu int: " + value);
        }
    }

    private static AssertionError unexpectedCard(String resource, List<NativeLabel> labels, String reason) {
        return new AssertionError("Nepodporovaný tvar natívnej karty " + resource + ". " + reason
            + " Skutočné labely: " + labels);
    }

    private static String suffix(String sku) {
        if (sku == null || !sku.matches("[A-Z][A-Z0-9]{0,11}-[0-9]{3}")) {
            throw new IllegalArgumentException("SKU musí mať formát napríklad KB-001.");
        }
        return sku.toLowerCase(Locale.ROOT).replace('-', '_');
    }
}
