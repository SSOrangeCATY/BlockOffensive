package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.settings.BoSettings;
import net.ptcrys.fpsmatch.editor.api.EditorId;

import com.google.gson.JsonPrimitive;

import java.util.Objects;
import java.util.OptionalInt;

public record BoMapRoot(Holder holder, String name, EditorId dimension, OptionalInt sourceGameDataVersion, BoSettings settings) {

    public BoMapRoot {
        Objects.requireNonNull(holder);
        Objects.requireNonNull(name);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(sourceGameDataVersion);
        Objects.requireNonNull(settings);
        BoDocumentCodec.text(new JsonPrimitive(name), "/name");
        if (settings.holder() != holder) throw BoDocumentCodec.field("/settings", "matching_holder");
        if (sourceGameDataVersion.isPresent() && sourceGameDataVersion.getAsInt() < 0) throw BoDocumentCodec.field("/sourceGameDataVersion", "nonnegative_int32");
        if (settings.extras().toJson().getAsJsonObject().size() != 0) throw BoDocumentCodec.field("/settings", "known_fields");
    }
}
