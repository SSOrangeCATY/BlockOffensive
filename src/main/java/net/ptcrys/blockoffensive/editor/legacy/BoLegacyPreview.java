package net.ptcrys.blockoffensive.editor.legacy;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;

import java.util.Objects;

/** Immutable structural preview; grants neither durable-save nor runtime-install authority. */
public record BoLegacyPreview(BoLegacySource.Holder holder, String mapName, EditorId dimensionId,
                              BoxCorners boundary, ExactJson.FrozenJson envelope, ExactJson.FrozenJson root,
                              ExactJson.FrozenJson cfg) {

    public BoLegacyPreview {
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(mapName, "mapName");
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(boundary, "boundary");
        Objects.requireNonNull(envelope, "envelope");
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(cfg, "cfg");
    }
}
