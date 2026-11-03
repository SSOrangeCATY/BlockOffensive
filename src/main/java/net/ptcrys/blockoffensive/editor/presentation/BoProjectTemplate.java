package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.BoMapDocumentType;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.ui.workbench.ProjectTemplate;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor;
import net.ptcrys.fpsmatch.editor.core.session.SessionRejection;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;

import java.util.List;
import java.util.Map;

/** BO's existing empty CS/DM graph plus only the real root parameters supported by its editor. */
public final class BoProjectTemplate implements ProjectTemplate<ObjectGraph> {

    public static final EditorId CATEGORY = EditorId.parse("blockoffensive:maps");
    private final boolean dm;

    public BoProjectTemplate(boolean dm) {
        this.dm = dm;
    }

    public EditorId category() {
        return CATEGORY;
    }

    public TextContent label() {
        return BoDocumentEditor.message(dm ? "dm" : "cs");
    }

    public EditorId documentType() {
        return dm ? BoMapValues.DM_DOCUMENT : BoMapValues.CS_DOCUMENT;
    }

    public Class<ObjectGraph> valueType() {
        return ObjectGraph.class;
    }

    public boolean requiresWorld() {
        return true;
    }

    public List<DocumentEditor.Field> fields() {
        return List.of(new DocumentEditor.Field("mapName", BoDocumentEditor.message("name"), DocumentEditor.Kind.TEXT, "new_map", new TextContent.Literal("")),
                new DocumentEditor.Field("dimension", BoDocumentEditor.message("dimension"), DocumentEditor.Kind.TEXT, "minecraft:overworld", new TextContent.Literal("")));
    }

    public ObjectGraph create(ExtensionRegistry registry, Map<String, String> raw) {
        String name = raw.get("mapName"), dimension = raw.get("dimension");
        if (name == null || name.isBlank() || name.length() > 4096) throw invalid("mapName");
        if (dimension == null) throw invalid("dimension");
        try {
            EditorId.parse(dimension);
        } catch (IllegalArgumentException failure) {
            throw invalid("dimension");
        }
        var type = new BoMapDocumentType(dm ? Holder.CS_DEATH_MATCH_MAPS : Holder.CS_GAME_MAPS).bind(registry);
        ObjectGraph graph = type.create();
        var editor = new BoDocumentEditor(dm).bind(registry);
        try {
            graph = editor.apply(graph, graph.rootId().toString(), "name", name);
        } catch (RuntimeException failure) {
            throw invalid("mapName");
        }
        try {
            graph = editor.apply(graph, graph.rootId().toString(), "dimension", dimension);
        } catch (RuntimeException failure) {
            throw invalid("dimension");
        }
        return type.snapshot(graph);
    }

    private static SessionRejection invalid(String field) {
        return new SessionRejection(List.of(new Problem(Problem.Severity.ERROR,
                EditorId.parse("editor:workbench/invalid_input"), field,
                new TextContent.Message("editor.workbench.invalid_template_parameter", List.of()))));
    }
}
