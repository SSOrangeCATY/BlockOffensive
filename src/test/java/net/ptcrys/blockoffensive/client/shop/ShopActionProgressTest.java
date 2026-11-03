package net.ptcrys.blockoffensive.client.shop;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ShopActionProgressTest {
    @Test
    void acknowledgedReplacementFinishesWithoutACountIncrease() {
        var progress = new ShopActionProgress<String>();
        progress.start(1, "rifle", 1, 1, 0);
        progress.reconcile(slot -> 1);
        assertTrue(progress.isBusy("rifle"));
        progress.accepted(1);
        assertFalse(progress.isBusy("rifle"));
        assertEquals(List.of(), progress.expire(120));
        progress.start(2, "rifle", 1, 1, 1);
        progress.accepted(1); // A duplicate old acknowledgement cannot release the new request.
        assertTrue(progress.isBusy("rifle"));
    }

    @Test
    void missingAcknowledgementStillNeedsObservedProgressOrTimeout() {
        var progress = new ShopActionProgress<String>();
        progress.start(1, "rifle", 1, 1, 0);
        progress.accepted(99);
        assertTrue(progress.isBusy("rifle"));
        assertEquals(List.of(), progress.expire(119));
        assertEquals(List.of(1L), progress.expire(120));
        assertFalse(progress.isBusy("rifle"));
        progress.start(2, "rifle", 1, 1, 121);
        progress.reconcile(slot -> 2);
        assertFalse(progress.isBusy("rifle"));
    }

    @Test
    void acknowledgedRefundAllowsNextRefundButRejectionSkipsFailedSlot() {
        var progress = new ShopActionProgress<String>();
        progress.requestRefundAll();
        progress.start(1, "rifle", 2, -1, 0);
        assertNull(progress.nextRefund(List.of("rifle", "pistol"), slot -> true));
        progress.accepted(1);
        assertEquals("rifle", progress.nextRefund(List.of("rifle", "pistol"), slot -> true));
        progress.start(2, "rifle", 2, -1, 1);
        progress.rejected(2);
        assertEquals("pistol", progress.nextRefund(List.of("rifle", "pistol"), slot -> true));
        progress.clear();
        assertNull(progress.nextRefund(List.of("rifle"), slot -> true));
    }
}
