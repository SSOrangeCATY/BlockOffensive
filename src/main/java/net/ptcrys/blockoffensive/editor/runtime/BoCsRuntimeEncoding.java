package net.ptcrys.blockoffensive.editor.runtime;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Immutable in-memory compatibility definitions; this value grants no runtime installation authority. */
public final class BoCsRuntimeEncoding implements BoMapRuntimeEncoding {

    private final String mapName;
    private final EditorId dimension;
    private final Set<EditorId> requiredDimensions;
    private final Set<String> requiredListeners;
    private final ExactJson.FrozenJson definition;
    private final ExactJson.FrozenJson config;
    private final Map<String, ExactJson.FrozenJson> listeners;

    BoCsRuntimeEncoding(String mapName, EditorId dimension, Set<EditorId> requiredDimensions,
                        Set<String> requiredListeners, ExactJson.FrozenJson definition,
                        ExactJson.FrozenJson config, Map<String, ExactJson.FrozenJson> listeners) {
        this.mapName = mapName;
        this.dimension = dimension;
        this.requiredDimensions = Collections.unmodifiableSet(new TreeSet<>(requiredDimensions));
        this.requiredListeners = Collections.unmodifiableSet(new TreeSet<>(requiredListeners));
        this.definition = definition;
        this.config = config;
        this.listeners = Collections.unmodifiableMap(new TreeMap<>(listeners));
    }

    public String mapName() {
        return mapName;
    }

    public EditorId dimension() {
        return dimension;
    }

    public Set<EditorId> requiredDimensions() {
        return requiredDimensions;
    }

    public Set<String> requiredListeners() {
        return requiredListeners;
    }

    public byte[] definitionBytes() {
        return definition.canonicalUtf8();
    }

    public byte[] configBytes() {
        return config.canonicalUtf8();
    }

    /** Each invocation owns every returned byte array. */
    public Map<String, byte[]> listenerDefinitions() {
        Map<String, byte[]> result = new TreeMap<>();
        listeners.forEach((name, value) -> result.put(name, value.canonicalUtf8()));
        return Collections.unmodifiableMap(result);
    }
}
