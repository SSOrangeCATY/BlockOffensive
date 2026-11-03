package net.ptcrys.blockoffensive.editor.settings;

import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

import java.util.Objects;

/** Fixed BO compatibility metadata, not an open property registration contract. */
public record BoSettingDescriptor(String key, ValueKind kind, Category category, Unit unit,
                                  ExactJson.FrozenJson defaultValue, TextContent.Message label) {

    public enum ValueKind {
        STRING,
        BOOLEAN,
        INT32,
        FLOAT32
    }

    public enum Category {
        MAP,
        PLAYER,
        MATCH,
        TEAM,
        ECONOMY,
        BOMB
    }

    public enum Unit {
        NONE,
        TICKS,
        SECONDS,
        RATIO,
        BLOCKS
    }

    public BoSettingDescriptor {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(defaultValue, "defaultValue");
        Objects.requireNonNull(label, "label");
    }
}
