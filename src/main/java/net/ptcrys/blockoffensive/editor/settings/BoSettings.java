package net.ptcrys.blockoffensive.editor.settings;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson.FrozenJson;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable settings snapshot; unknown members carry no dependency-safety certification. */
public final class BoSettings {

    private final Holder holder;
    private final Map<String, FrozenJson> values;
    private final FrozenJson extras;
    private final Set<String> defaultedKeys;
    private final FrozenJson json;

    // Issued only after the codec has validated every known value and the merged JSON budget.
    BoSettings(Holder holder, Map<String, FrozenJson> values, FrozenJson extras,
               Set<String> defaultedKeys, FrozenJson json) {
        this.holder = Objects.requireNonNull(holder, "holder");
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        this.extras = Objects.requireNonNull(extras, "extras");
        this.defaultedKeys = Collections.unmodifiableSet(new LinkedHashSet<>(defaultedKeys));
        this.json = Objects.requireNonNull(json, "json");
    }

    public Holder holder() {
        return holder;
    }

    public Map<String, FrozenJson> values() {
        return values;
    }

    public FrozenJson extras() {
        return extras;
    }

    public Set<String> defaultedKeys() {
        return defaultedKeys;
    }

    public FrozenJson toJson() {
        return json;
    }
}
