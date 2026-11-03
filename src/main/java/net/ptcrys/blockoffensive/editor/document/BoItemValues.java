package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemType;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;

import java.util.Map;
import java.util.Set;

/** BO owns its item declarations through the same public Java contract as third-party modules. */
public final class BoItemValues {

    public static final EditorId MODULE = EditorId.parse("blockoffensive:editor_items");
    public static final EditorId ITEM = EditorId.parse("blockoffensive:registered_item");

    private BoItemValues() {}

    public static void register(ExtensionRegistryBuilder builder, String buildVersion) {
        ModuleSpec module = new ModuleSpec(MODULE, buildVersion, new ApiVersion(1, 0), Set.of(), Set.of());
        BasicItemType type = new BasicItemType(ITEM, Map.of(
                EditorId.parse("blockoffensive:bomb_disposal_kit"), BasicItemType.TagMode.EMPTY));
        builder.define(ValueTypes.KIND);
        builder.define(LegacyItems.KIND);
        builder.addModule(module);
        ContributionKey value = new ContributionKey(ValueTypes.KIND.id(), ITEM);
        builder.add(ValueTypes.KIND, new Contribution(value, MODULE, Contribution.Side.COMMON, Set.of()), type);
        builder.add(LegacyItems.KIND, new Contribution(new ContributionKey(LegacyItems.KIND.id(), ITEM),
                MODULE, Contribution.Side.COMMON, Set.of(value)), type);
    }
}
