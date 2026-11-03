package net.ptcrys.blockoffensive.editor.runtime;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;

import java.util.Map;
import java.util.UUID;

/** Pure synchronous CS wire encoder. Host authentication and installation are separate operations. */
public final class BoCsRuntimeEncoder {

    private BoCsRuntimeEncoder() {}

    public static BoCsRuntimeEncoding encode(ExtensionRegistry registry, ObjectGraph graph,
                                             Map<UUID, ExactJson.FrozenJson> nativeItems) {
        return (BoCsRuntimeEncoding) BoMapRuntimeEncoder.encode(Holder.CS_GAME_MAPS, registry, graph, nativeItems);
    }
}
