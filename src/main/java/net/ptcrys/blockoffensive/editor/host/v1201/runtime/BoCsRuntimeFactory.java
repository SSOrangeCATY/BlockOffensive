package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.runtime.BoCsRuntimeEncoding;
import net.ptcrys.blockoffensive.map.CSGameMap;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactories;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactory;
import net.ptcrys.fpsmatch.editor.common.ui.workbench.RuntimeInstallationProfile;

import java.util.List;

/** CS uses the same saved-bundle, accurate-instance installation and recovery protocol as DM. */
public final class BoCsRuntimeFactory {

    public static final EditorId ID = EditorId.parse("blockoffensive:cs_map_1_20_1");

    private BoCsRuntimeFactory() {}

    public static void register(ExtensionRegistryBuilder builder) {
        NativeMapFactories.register(builder, ID, BoMapValues.MODULE, new NativeMapFactory<>(
                BoCsSavedRuntimeAdapter.ID, BoCsRuntimeEncoding.class, BoCsRuntimeEncoding::requiredDimensions,
                (input, target, name, cancelled) -> BoMapRuntimeBuilder.construct(input, target, name, cancelled, true)));
        RuntimeInstallationProfile.register(builder, ID, BoMapValues.MODULE, new RuntimeInstallationProfile(
                BoMapValues.CS_DOCUMENT, BoCsSavedRuntimeAdapter.ID, ID, CSGameMap.TYPE,
                new TextContent.Message("blockoffensive.editor.install.cs", List.of())));
    }
}
