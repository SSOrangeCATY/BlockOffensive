package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoding;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactories;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactory;

/** Typed DM contribution; shared construction preserves complete item and lifecycle validation. */
public final class BoDmRuntimeFactory {

    public static final EditorId ID = EditorId.parse("blockoffensive:csdm_map_1_20_1");

    private BoDmRuntimeFactory() {}

    public static void register(ExtensionRegistryBuilder builder) {
        NativeMapFactories.register(builder, ID, BoMapValues.MODULE, new NativeMapFactory<>(
                BoDmSavedRuntimeAdapter.ID, BoDmRuntimeEncoding.class,
                BoDmRuntimeEncoding::requiredDimensions, (input, target, name, cancelled) -> BoMapRuntimeBuilder.construct(input, target, name, cancelled, false)));
        net.ptcrys.fpsmatch.editor.common.ui.workbench.RuntimeInstallationProfile.register(builder, ID,
                BoMapValues.MODULE, new net.ptcrys.fpsmatch.editor.common.ui.workbench.RuntimeInstallationProfile(
                        BoMapValues.DM_DOCUMENT, BoDmSavedRuntimeAdapter.ID, ID, CSDeathMatchMap.TYPE,
                        new net.ptcrys.fpsmatch.editor.api.TextContent.Message("blockoffensive.editor.install.dm", java.util.List.of())));
    }
}
