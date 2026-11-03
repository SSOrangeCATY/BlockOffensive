package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record BoShopSlot(EditorId category, int defaultCost, int maxBuyCount, int groupId, List<UUID> listeners) {

    public BoShopSlot {
        Objects.requireNonNull(category);
        Objects.requireNonNull(listeners);
        if (listeners.size() > ObjectGraphCodec.MAX_OBJECTS) {
            throw BoDocumentCodec.field("/listeners", "bounded_uuid_array");
        }
        listeners = List.copyOf(listeners);
        if (!Set.of("blockoffensive:equipment", "blockoffensive:pistol", "blockoffensive:mid_rank", "blockoffensive:rifle", "blockoffensive:throwable").contains(category.toString())) throw BoDocumentCodec.field("/category", "shop_category");
        if (new HashSet<>(listeners).size() != listeners.size()) throw BoDocumentCodec.field("/listeners", "unique_uuid_array");
    }
}
