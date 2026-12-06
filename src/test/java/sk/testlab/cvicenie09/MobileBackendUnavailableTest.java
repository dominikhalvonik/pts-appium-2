package sk.testlab.cvicenie09;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import sk.testlab.cvicenie09.pages.OrderDetailPage;
import sk.testlab.cvicenie09.pages.OrdersPage;
import sk.testlab.cvicenie09.support.BackendFaultProxy;
import sk.testlab.cvicenie09.support.MobileTestExtension;

@Tag("mobile")
@DisplayName("Pri HTTP 503 sa skončí načítavanie; po obnovení možno zobraziť tú istú objednávku")
public class MobileBackendUnavailableTest {
    @RegisterExtension final MobileTestExtension mobile = new MobileTestExtension(true);

    @Test
    void showsAnErrorAndRecoversAfterOrderHistoryReturns() {
        mobile.catalog().openAccount().login(mobile.fixture().email(), mobile.fixture().password());
        OrdersPage orders = OrdersPage.open(mobile.driver(), mobile.config().timeout()).awaitReady();
        BackendFaultProxy proxy = mobile.proxy();
        int forwardedBeforeOutage = proxy.forwardedHistoryRequests();
        assertTrue(forwardedBeforeOutage > 0, "História sa najprv musí načítať cez priechodný proxy.");

        System.out.println("[KROK] Iba GET /orders dostane riadenú odpoveď HTTP 503");
        proxy.failOrderHistory();
        try {
            OrdersPage.ErrorSnapshot error = orders.refresh().awaitError(BackendFaultProxy.FAULT_CODE);
            assertAll("Dohodnuté kritérium chyby načítania histórie",
                () -> assertEquals("SIMULATED_OUTAGE", error.code()),
                () -> assertFalse(error.message().isBlank(), "Používateľ musí dostať vysvetlenie chyby."),
                () -> assertFalse(error.loadingVisible(), "Načítavanie nesmie zostať visieť."),
                () -> assertEquals(0, error.listEntryCount(), "Starý zoznam nemá predstierať úspešné načítanie."),
                () -> assertTrue(error.pageSummary().isBlank(), "Súhrn úspešného načítania musí byť prázdny."),
                () -> assertTrue(proxy.simulatedFailures() >= 1, "Chyba musí pochádzať z riadenej simulácie."));
            assertEquals(forwardedBeforeOutage, proxy.forwardedHistoryRequests(), "Zablokované volanie sa nesmie poslať na PHP.");
            // Priamy API klient obchádza proxy. Skutočný backend aj pripravená objednávka žijú.
            assertEquals(mobile.order().id(), mobile.fixture().api().order(mobile.order().id()).id());
        } finally {
            proxy.restore();
        }

        System.out.println("[KROK] Obnovenie cez tlačidlo aplikácie po návrate služby");
        orders.refresh().awaitReady();
        assertAll("Obnovenie služby",
            () -> assertFalse(orders.errorVisible()),
            () -> assertFalse(orders.loadingVisible()),
            () -> assertTrue(proxy.forwardedHistoryRequests() > forwardedBeforeOutage));
        OrderDetailPage detail = orders.openExactOrder(mobile.order().id());
        assertAll("Tá istá objednávka po obnovení",
            () -> assertEquals(mobile.order().id(), detail.orderId()),
            () -> assertEquals("created", detail.status()),
            () -> assertEquals(8563, detail.totalCents()),
            () -> assertEquals(1L, mobile.fixture().api().orders().total()));
    }
}
