package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.core.types.DocumentTypes;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;

import java.util.Set;

public final class BoMapValues {

    public static final EditorId MODULE = EditorId.parse("blockoffensive:editor_maps");
    public static final EditorId ROOT = EditorId.parse("blockoffensive:map_root");
    public static final EditorId SLOT = EditorId.parse("blockoffensive:shop_slot");
    public static final EditorId DEMOLITION = EditorId.parse("blockoffensive:demolition");
    public static final EditorId CS_DOCUMENT = EditorId.parse("blockoffensive:cs_map");
    public static final EditorId DM_DOCUMENT = EditorId.parse("blockoffensive:csdm_map");

    private BoMapValues() {}

    public static void register(ExtensionRegistryBuilder b, String version) {
        b.define(DocumentTypes.KIND);
        b.define(ValueTypes.KIND);
        b.addModule(new ModuleSpec(MODULE, version, new ApiVersion(1, 0), Set.of(), Set.of()));
        add(b, ROOT, BoMapRoot.class);
        add(b, SLOT, BoShopSlot.class);
        add(b, DEMOLITION, BoDemolition.class);
        b.add(DocumentTypes.KIND, new Contribution(new ContributionKey(DocumentTypes.KIND.id(), CS_DOCUMENT), MODULE, Contribution.Side.COMMON, Set.of()), new BoMapDocumentType(Holder.CS_GAME_MAPS));
        b.add(DocumentTypes.KIND, new Contribution(new ContributionKey(DocumentTypes.KIND.id(), DM_DOCUMENT), MODULE, Contribution.Side.COMMON, Set.of()), new BoMapDocumentType(Holder.CS_DEATH_MATCH_MAPS));
        net.ptcrys.fpsmatch.editor.core.editing.DocumentEditors.register(b, CS_DOCUMENT, MODULE,
                new net.ptcrys.blockoffensive.editor.presentation.BoDocumentEditor(false));
        net.ptcrys.fpsmatch.editor.core.editing.DocumentEditors.register(b, DM_DOCUMENT, MODULE,
                new net.ptcrys.blockoffensive.editor.presentation.BoDocumentEditor(true));
        net.ptcrys.fpsmatch.editor.common.ui.workbench.ProjectTemplates.registerCategory(b,
                net.ptcrys.blockoffensive.editor.presentation.BoProjectTemplate.CATEGORY, MODULE,
                new net.ptcrys.fpsmatch.editor.api.TextContent.Message("blockoffensive.editor.workbench.project_category", java.util.List.of()));
        net.ptcrys.fpsmatch.editor.common.ui.workbench.ProjectTemplates.register(b, CS_DOCUMENT, MODULE,
                new net.ptcrys.blockoffensive.editor.presentation.BoProjectTemplate(false));
        net.ptcrys.fpsmatch.editor.common.ui.workbench.ProjectTemplates.register(b, DM_DOCUMENT, MODULE,
                new net.ptcrys.blockoffensive.editor.presentation.BoProjectTemplate(true));
        for (var holder : net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder.values()) {
            for (var kind : net.ptcrys.blockoffensive.editor.presentation.BoSpatialCreator.Kind.values()) {
                if (holder == Holder.CS_DEATH_MATCH_MAPS && kind == net.ptcrys.blockoffensive.editor.presentation.BoSpatialCreator.Kind.BOMB_AREA) continue;
                net.ptcrys.fpsmatch.editor.core.editing.DocumentEditors.registerCreator(b,
                        net.ptcrys.blockoffensive.editor.presentation.BoSpatialCreator.id(holder, kind), MODULE,
                        new net.ptcrys.blockoffensive.editor.presentation.BoSpatialCreator(holder, kind));
            }
        }
        for (var holder : Holder.values()) {
            for (var kind : net.ptcrys.blockoffensive.editor.presentation.BoRuleCreator.Kind.values()) {
                net.ptcrys.fpsmatch.editor.core.editing.DocumentEditors.registerCreator(b,
                        net.ptcrys.blockoffensive.editor.presentation.BoRuleCreator.id(holder, kind), MODULE,
                        new net.ptcrys.blockoffensive.editor.presentation.BoRuleCreator(holder, kind));
            }
        }
        for (var holder : Holder.values()) {
            for (var kind : net.ptcrys.blockoffensive.editor.presentation.BoCommerceCreator.Kind.values()) {
                net.ptcrys.fpsmatch.editor.core.editing.DocumentEditors.registerCreator(b,
                        net.ptcrys.blockoffensive.editor.presentation.BoCommerceCreator.id(holder, kind), MODULE,
                        new net.ptcrys.blockoffensive.editor.presentation.BoCommerceCreator(holder, kind));
            }
        }
        net.ptcrys.fpsmatch.editor.core.editing.DocumentEditors.registerImporter(b, EditorId.parse("blockoffensive:legacy_cs"), MODULE,
                new net.ptcrys.blockoffensive.editor.presentation.BoDocumentImporter(false));
        net.ptcrys.fpsmatch.editor.core.editing.DocumentEditors.registerImporter(b, EditorId.parse("blockoffensive:legacy_dm"), MODULE,
                new net.ptcrys.blockoffensive.editor.presentation.BoDocumentImporter(true));
        net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.register(b, MODULE,
                new net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplate(EditorId.parse("blockoffensive:map_data"), 3,
                        new net.ptcrys.fpsmatch.editor.api.TextContent.Message("editor.workbench.map_data", java.util.List.of()),
                        java.util.List.of(
                                new net.ptcrys.fpsmatch.editor.common.ui.model.PanelSpec(net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.PROJECT, true),
                                new net.ptcrys.fpsmatch.editor.common.ui.model.PanelSpec(net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.RESOURCES, true),
                                new net.ptcrys.fpsmatch.editor.common.ui.model.PanelSpec(net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.OBJECTS, true),
                                new net.ptcrys.fpsmatch.editor.common.ui.model.PanelSpec(net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.VIEWPORT, false),
                                new net.ptcrys.fpsmatch.editor.common.ui.model.PanelSpec(net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.INSPECTOR, true),
                                new net.ptcrys.fpsmatch.editor.common.ui.model.PanelSpec(net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.PROBLEMS, true),
                                new net.ptcrys.fpsmatch.editor.common.ui.model.PanelSpec(net.ptcrys.fpsmatch.editor.common.ui.model.WorkspaceTemplates.TASKS, true))),
                Set.of(new ContributionKey(DocumentTypes.KIND.id(), CS_DOCUMENT), new ContributionKey(DocumentTypes.KIND.id(), DM_DOCUMENT)));
    }

    private static <T> void add(ExtensionRegistryBuilder b, EditorId id, Class<T> type) {
        b.add(ValueTypes.KIND, new Contribution(new ContributionKey(ValueTypes.KIND.id(), id), MODULE, Contribution.Side.COMMON, Set.of()), new BoObjectType<>(type, id));
    }
}
