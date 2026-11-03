package net.ptcrys.blockoffensive.client.key;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DismantleInteractionPriorityTest {

    // GLFW's stable input action values; the pure test suite has no LWJGL runtime.
    private static final int RELEASE = 0, PRESS = 1, REPEAT = 2;

    @Test
    void currentParticipantsShareC4PriorityRegardlessOfServerRole() {
        // Both sides are participants; the server separately decides who may defuse.
        assertTrue(DismantleInteractionPriority.shouldConsumeInventory(true, true, true, true, true));
    }

    @Test
    void inventorySurvivesEveryContextWhereC4DoesNotOwnTheKey() {
        // Rebinding inventory, non-CS/not-started/no-map, dead/spectator/unjoined,
        // GUI/overlay, and missed/occluded/out-of-reach/deleting C4, respectively.
        assertFalse(DismantleInteractionPriority.shouldConsumeInventory(false, true, true, true, true));
        assertFalse(DismantleInteractionPriority.shouldConsumeInventory(true, false, true, true, true));
        assertFalse(DismantleInteractionPriority.shouldConsumeInventory(true, true, false, true, true));
        assertFalse(DismantleInteractionPriority.shouldConsumeInventory(true, true, true, false, true));
        assertFalse(DismantleInteractionPriority.shouldConsumeInventory(true, true, true, true, false));
    }

    @Test
    void repeatsCannotReacquireInventoryAndReleaseSurvivesContextLoss() {
        DismantleInputEdge edge = new DismantleInputEdge();
        assertEquals(Optional.of(true), edge.accept(true, PRESS, true));
        assertEquals(Optional.empty(), edge.accept(true, REPEAT, true));
        assertEquals(Optional.empty(), edge.accept(true, PRESS, true));

        // A GUI, death, or leaving the game may invalidate the priority context while held.
        assertFalse(DismantleInteractionPriority.shouldConsumeInventory(true, false, false, false, false));
        assertEquals(Optional.of(false), edge.accept(true, RELEASE, false));
        assertEquals(Optional.empty(), edge.accept(true, RELEASE, false));
        assertEquals(Optional.of(true), edge.accept(true, PRESS, true));
    }

    @Test
    void unrelatedKeysAndPressesOutsideGameDoNotLatch() {
        DismantleInputEdge edge = new DismantleInputEdge();
        assertEquals(Optional.empty(), edge.accept(false, PRESS, true));
        assertEquals(Optional.empty(), edge.accept(true, PRESS, false));
        assertEquals(Optional.empty(), edge.accept(true, RELEASE, false));
    }
}
