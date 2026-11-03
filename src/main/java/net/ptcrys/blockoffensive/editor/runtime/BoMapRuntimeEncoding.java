package net.ptcrys.blockoffensive.editor.runtime;

import net.ptcrys.fpsmatch.editor.api.EditorId;

import java.util.Map;
import java.util.Set;

/** Immutable compatibility input shared by CS and DM; grants no installation authority. */
public interface BoMapRuntimeEncoding {

    String mapName();

    EditorId dimension();

    Set<EditorId> requiredDimensions();

    Set<String> requiredListeners();

    byte[] definitionBytes();

    byte[] configBytes();

    /** Each invocation owns every returned byte array. */
    Map<String, byte[]> listenerDefinitions();
}
