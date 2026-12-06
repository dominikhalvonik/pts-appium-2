package sk.testlab.cvicenie09;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import sk.testlab.cvicenie09.api.OrderSnapshot;
import sk.testlab.cvicenie09.pages.LoginPage;
import sk.testlab.cvicenie09.pages.OrderDetailPage;
import sk.testlab.cvicenie09.pages.OrdersPage;
import sk.testlab.cvicenie09.support.MobileTestExtension;

@Tag("mobile")
@DisplayName("API objednávka zostáva po resete lokálnych dát a správne sa zobrazí v mobile")
public class MobileOrderFromApiTest {
    @RegisterExtension final MobileTestExtension mobile = new MobileTestExtension();

    @Test
    void showsTheExactOrderCreatedThroughApi() {
        // Fixture + order vznikli v beforeEach ešte pred vytvorením Android relácie.
        OrderSnapshot apiOrder = mobile.order();
        assertAll("Nezávislé očakávania referenčnej objednávky",
            () -> assertEquals("created", apiOrder.status()),
            () -> assertEquals("EUR", apiOrder.currency()),
            () -> assertEquals(8970L, apiOrder.subtotalCents()),
            () -> assertEquals(897L, apiOrder.discountCents()),
            () -> assertEquals(490L, apiOrder.shippingCents()),
            () -> assertEquals(8563L, apiOrder.totalCents()),
            () -> assertEquals(mobile.fixture().email(), apiOrder.customerEmail()),
            () -> assertEquals(2, apiOrder.items().size()),
            () -> assertEquals(Set.of("KB-001", "MS-001"), apiOrder.items().stream().map(i -> i.sku()).collect(Collectors.toSet())));

        System.out.println("[KROK] Prihlásenie nového fixture účtu v natívnej aplikácii");
        mobile.catalog().openAccount().login(mobile.fixture().email(), mobile.fixture().password());
        LoginPage account = LoginPage.open(mobile.driver(), mobile.config().timeout());
        assertAll("Identita mobilnej relácie",
            () -> assertEquals(mobile.fixture().email(), account.accountEmail()),
            () -> assertEquals(mobile.fixture().workspaceCode(), account.accountWorkspace()));

        System.out.println("[KROK] Otvorenie presného UUID " + apiOrder.id());
        OrderDetailPage detail = OrdersPage.open(mobile.driver(), mobile.config().timeout())
            .awaitReady().openExactOrder(apiOrder.id());
        assertAll("Detail objednávky v mobilnom GUI",
            () -> assertEquals(apiOrder.id(), detail.orderId(), "UUID identifikuje tú istú objednávku."),
            () -> assertEquals(apiOrder.orderNumber(), detail.orderNumber()),
            () -> assertEquals("created", detail.status()),
            () -> assertEquals(mobile.fixture().email(), detail.customerEmail()),
            () -> assertEquals(8970, detail.subtotalCents()),
            () -> assertEquals(897, detail.discountCents()),
            () -> assertEquals(490, detail.shippingCents()),
            () -> assertEquals(8563, detail.totalCents(), "Viditeľná suma musí byť 85,63 €."),
            () -> assertEquals(8563, detail.rawTotalCents(), "Samostatný údaj v centoch musí súhlasiť."),
            () -> assertEquals(2, detail.itemCount()));

        System.out.println("[KROK] Názvy, SKU, množstvá, jednotkové a riadkové ceny položiek");
        OrderDetailPage.ItemSnapshot keyboard = detail.item("KB-001");
        OrderDetailPage.ItemSnapshot mouse = detail.item("MS-001");
        assertAll("Položky sa overujú konkrétnymi hodnotami",
            () -> assertEquals("KB-001", keyboard.sku()),
            () -> assertEquals("Mechanická klávesnica", keyboard.name()),
            () -> assertEquals(2, keyboard.quantity()),
            () -> assertEquals(3490, keyboard.unitPriceCents()),
            () -> assertEquals(6980, keyboard.lineTotalCents()),
            () -> assertEquals("MS-001", mouse.sku()),
            () -> assertEquals("Bezdrôtová myš", mouse.name()),
            () -> assertEquals(1, mouse.quantity()),
            () -> assertEquals(1990, mouse.unitPriceCents()),
            () -> assertEquals(1990, mouse.lineTotalCents()));

        // Čítanie detailu ani reset klienta nesmú vytvoriť ďalšiu objednávku.
        assertEquals(1L, mobile.fixture().api().orders().total());
    }
}
