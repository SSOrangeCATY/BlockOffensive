package net.ptcrys.blockoffensive.editor.document;

import java.util.Objects;
import java.util.UUID;

public record BoDemolition(UUID team) {

    public BoDemolition {
        Objects.requireNonNull(team);
    }
}
