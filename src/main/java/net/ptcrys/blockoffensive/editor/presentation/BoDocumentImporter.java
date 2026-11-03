package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentImporter;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;

import java.util.*;

/** Explicit old-holder import; unsupported weapon dependencies keep the original converter refusal. */
public record BoDocumentImporter(boolean dm) implements DocumentImporter<ObjectGraph> {

    @Override
    public EditorId documentType() {
        return dm ? BoMapValues.DM_DOCUMENT : BoMapValues.CS_DOCUMENT;
    }

    @Override
    public Class<ObjectGraph> valueType() {
        return ObjectGraph.class;
    }

    @Override
    public TextContent label() {
        return text(dm ? "import_dm" : "import_cs");
    }

    @Override
    public List<Input> inputs() {
        return List.of(new Input("definition", text("definition"), false, true),
                new Input("cfg", text("cfg"), false, true), new Input("listeners", text("listeners"), true, false));
    }

    @Override
    public Result<ObjectGraph> convert(ExtensionRegistry registry, Map<String, byte[]> sources, UUID seed) {
        Map<String, byte[]> listeners = new TreeMap<>();
        sources.forEach((name, bytes) -> {
            if (name.startsWith("listeners/")) {
                String filename = name.substring(10);
                String key = filename.endsWith(".json") ? filename.substring(0, filename.length() - 5) : filename;
                if (listeners.putIfAbsent(key, bytes) != null) throw new IllegalArgumentException("duplicate listener name");
            }
        });
        var conversion = BoLegacyDocumentConverter.convert(registry,
                dm ? Holder.CS_DEATH_MATCH_MAPS : Holder.CS_GAME_MAPS,
                Objects.requireNonNull(sources.get("definition")), Objects.requireNonNull(sources.get("cfg")), listeners, seed);
        return new Result<>(conversion.graph(), conversion.problems());
    }

    private static TextContent text(String key) {
        return new TextContent.Message("blockoffensive.editor.workbench." + key, List.of());
    }
}
