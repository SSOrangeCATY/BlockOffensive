package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.settings.BoSettingDescriptor;
import net.ptcrys.blockoffensive.editor.settings.BoSettingSchema;
import net.ptcrys.blockoffensive.editor.settings.BoSettings;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsResult;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectReference;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

final class BoObjectType<T> implements ObjectType<T> {

    private final Class<T> type;
    private final EditorId id;

    BoObjectType(Class<T> type, EditorId id) {
        this.type = type;
        this.id = id;
    }

    @Override
    public Class<T> valueType() {
        return type;
    }

    @Override
    public EditorId role() {
        return id;
    }

    @Override
    public EditorId codecId() {
        return new EditorId(id.namespace(), id.path() + "_json");
    }

    @Override
    public int schemaVersion() {
        return 1;
    }

    @Override
    public Set<Integer> readableSchemas() {
        return Set.of(1);
    }

    @Override
    public T snapshot(T value) {
        return type.cast(Objects.requireNonNull(value));
    }

    @Override
    public List<Problem> validate(T value) {
        snapshot(value);
        return List.of();
    }

    @Override
    public DocumentDependencies dependencies(T value) {
        snapshot(value);
        return BoDocumentCodec.EMPTY_DEPENDENCIES;
    }

    @Override
    public Set<ObjectReference> references(T value) {
        snapshot(value);
        Set<ObjectReference> refs = new LinkedHashSet<>();
        if (value instanceof BoShopSlot slot) {
            for (UUID listener : slot.listeners()) {
                refs.add(new ObjectReference(EditorId.parse("blockoffensive:listeners"), listener));
            }
        } else if (value instanceof BoDemolition demolition) {
            refs.add(new ObjectReference(EditorId.parse("blockoffensive:blast_team"), demolition.team()));
        }
        return Set.copyOf(refs);
    }

    @Override
    public byte[] encode(T value) {
        snapshot(value);
        JsonObject j = new JsonObject();
        if (value instanceof BoMapRoot root) {
            j.addProperty("holder", root.holder().name());
            j.addProperty("name", root.name());
            j.addProperty("dimension", root.dimension().toString());
            if (root.sourceGameDataVersion().isPresent()) j.addProperty("sourceGameDataVersion", root.sourceGameDataVersion().getAsInt());
            else j.add("sourceGameDataVersion", JsonNull.INSTANCE);
            j.add("settings", root.settings().toJson().toJson());
            JsonArray defaulted = new JsonArray();
            root.settings().defaultedKeys().stream().sorted().forEach(defaulted::add);
            j.add("defaultedSettings", defaulted);
        } else if (value instanceof BoShopSlot slot) {
            j.addProperty("category", slot.category().toString());
            j.addProperty("defaultCost", slot.defaultCost());
            j.addProperty("maxBuyCount", slot.maxBuyCount());
            j.addProperty("groupId", slot.groupId());
            JsonArray listeners = new JsonArray();
            slot.listeners().forEach(v -> listeners.add(v.toString()));
            j.add("listeners", listeners);
        } else if (value instanceof BoDemolition demolition) j.addProperty("team", demolition.team().toString());
        return BoDocumentCodec.freeze(j).canonicalUtf8();
    }

    @Override
    public T decode(int schema, byte[] bytes) {
        List<String> fields;
        if (type == BoMapRoot.class) {
            fields = List.of("holder", "name", "dimension", "sourceGameDataVersion",
                    "settings", "defaultedSettings");
        } else if (type == BoShopSlot.class) {
            fields = List.of("category", "defaultCost", "maxBuyCount", "groupId", "listeners");
        } else {
            fields = List.of("team");
        }
        JsonObject j = BoDocumentCodec.object(BoDocumentCodec.read(schema, bytes), "", fields);
        Object value;
        if (type == BoMapRoot.class) {
            Holder holder;
            try {
                holder = Holder.valueOf(BoDocumentCodec.text(j.get("holder"), "/holder"));
            } catch (IllegalArgumentException invalid) {
                throw BoDocumentCodec.field("/holder", "holder");
            }
            String name = BoDocumentCodec.text(j.get("name"), "/name");
            EditorId dimension = BoDocumentCodec.id(j.get("dimension"), "/dimension");
            OptionalInt data = OptionalInt.empty();
            if (!j.get("sourceGameDataVersion").isJsonNull()) {
                int number = BoDocumentCodec.integerValue(j.get("sourceGameDataVersion"), "/sourceGameDataVersion");
                if (number < 0) throw BoDocumentCodec.field("/sourceGameDataVersion", "nonnegative_int32");
                data = OptionalInt.of(number);
            }
            BoSettingSchema settingsSchema = BoSettingSchema.forHolder(holder);
            JsonObject settings = BoDocumentCodec.object(j.get("settings"), "/settings", new ArrayList<>(settingsSchema.byKey().keySet()));
            // Validate the complete supplied representation before deleting provenance-marked defaults.
            BoSettingsResult complete = BoSettingsCodec.decode(holder, ExactJson.freeze(settings));
            if (complete.settings().isEmpty()) throw BoDocumentCodec.field("/settings", "typed_settings");
            JsonElement markers = j.get("defaultedSettings");
            if (!markers.isJsonArray()) throw BoDocumentCodec.field("/defaultedSettings", "unique_known_key_array");
            Set<String> seen = new HashSet<>();
            int index = 0;
            for (JsonElement marker : markers.getAsJsonArray()) {
                String key = BoDocumentCodec.text(marker, "/defaultedSettings/" + index++);
                BoSettingDescriptor descriptor = settingsSchema.byKey().get(key);
                if (descriptor == null || !seen.add(key) || !descriptor.defaultValue().equals(ExactJson.freeze(settings.get(key)))) throw BoDocumentCodec.field("/defaultedSettings", "default_value_keys");
            }
            seen.forEach(settings::remove);
            BoSettings restored = BoSettingsCodec.decode(holder, ExactJson.freeze(settings)).settings().orElseThrow(() -> BoDocumentCodec.field("/settings", "typed_settings"));
            value = new BoMapRoot(holder, name, dimension, data, restored);
        } else if (type == BoShopSlot.class) {
            JsonElement listeners = j.get("listeners");
            if (!listeners.isJsonArray()) throw BoDocumentCodec.field("/listeners", "uuid_array");
            if (listeners.getAsJsonArray().size() > net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec.MAX_OBJECTS) {
                throw BoDocumentCodec.field("/listeners", "bounded_uuid_array");
            }
            List<UUID> ids = new ArrayList<>();
            int index = 0;
            for (JsonElement listener : listeners.getAsJsonArray()) ids.add(BoDocumentCodec.uuid(listener, "/listeners/" + index++));
            value = new BoShopSlot(BoDocumentCodec.id(j.get("category"), "/category"), BoDocumentCodec.integerValue(j.get("defaultCost"), "/defaultCost"), BoDocumentCodec.integerValue(j.get("maxBuyCount"), "/maxBuyCount"), BoDocumentCodec.integerValue(j.get("groupId"), "/groupId"), ids);
        } else value = new BoDemolition(BoDocumentCodec.uuid(j.get("team"), "/team"));
        return type.cast(value);
    }
}
