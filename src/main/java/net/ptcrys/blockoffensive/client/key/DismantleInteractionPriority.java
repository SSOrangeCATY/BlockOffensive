package net.ptcrys.blockoffensive.client.key;

/** C4 interaction owns a shared inventory key only for a visible, active participant. */
final class DismantleInteractionPriority {

    private DismantleInteractionPriority() {}

    static boolean canInspect(boolean sameKey, boolean activeCsMatch, boolean aliveParticipant, boolean gameplayVisible) {
        return sameKey && activeCsMatch && aliveParticipant && gameplayVisible;
    }

    static boolean shouldConsumeInventory(boolean sameKey, boolean activeCsMatch, boolean aliveParticipant,
                                          boolean gameplayVisible, boolean liveC4Hit) {
        return canInspect(sameKey, activeCsMatch, aliveParticipant, gameplayVisible) && liveC4Hit;
    }
}
