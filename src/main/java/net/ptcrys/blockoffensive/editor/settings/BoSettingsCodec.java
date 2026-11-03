package net.ptcrys.blockoffensive.editor.settings;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.settings.BoSettingDescriptor.ValueKind;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson.FrozenJson;
import net.ptcrys.fpsmatch.editor.common.codec.JsonContractException;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Pure, stateless conversion of strict frozen CFG values to BO settings snapshots. */
public final class BoSettingsCodec {

    private BoSettingsCodec() {}

    /** Returns the stable initial values before any external legacy CFG was loaded. */
    public static BoSettings defaults(Holder holder) {
        BoSettingSchema schema = BoSettingSchema.forHolder(holder);
        Map<String, FrozenJson> values = new LinkedHashMap<>();
        JsonObject merged = new JsonObject();
        for (BoSettingDescriptor descriptor : schema.descriptors()) {
            values.put(descriptor.key(), descriptor.defaultValue());
            merged.add(descriptor.key(), descriptor.defaultValue().toJson());
        }
        return new BoSettings(holder, values, ExactJson.freeze(new JsonObject()),
                new LinkedHashSet<>(values.keySet()), ExactJson.freeze(merged));
    }

    /** Validates all supplied known fields; missing fields receive defaults and provenance. */
    public static BoSettingsResult decode(Holder holder, FrozenJson cfg) {
        BoSettingSchema schema = BoSettingSchema.forHolder(holder);
        JsonElement input = Objects.requireNonNull(cfg, "cfg").toJson();
        if (!input.isJsonObject()) {
            return failure(List.of(SettingsMessages.rootInvalid()));
        }
        JsonObject merged = input.getAsJsonObject();
        Map<String, FrozenJson> values = new LinkedHashMap<>();
        Set<String> defaulted = new LinkedHashSet<>();
        List<Problem> problems = new ArrayList<>();
        for (BoSettingDescriptor descriptor : schema.descriptors()) {
            String key = descriptor.key();
            if (!merged.has(key)) {
                values.put(key, descriptor.defaultValue());
                defaulted.add(key);
                merged.add(key, descriptor.defaultValue().toJson());
            } else if (!valid(descriptor.kind(), merged.get(key))) {
                problems.add(SettingsMessages.valueInvalid(key, descriptor.kind()));
            } else {
                values.put(key, ExactJson.freeze(merged.get(key)));
            }
        }
        if (!problems.isEmpty()) {
            return failure(problems);
        }
        JsonObject unknown = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : merged.entrySet()) {
            if (!schema.byKey().containsKey(entry.getKey())) {
                unknown.add(entry.getKey(), entry.getValue());
            }
        }
        final FrozenJson complete;
        final FrozenJson extras;
        try {
            // Certify the entire result after defaults are added, not just each scalar.
            complete = ExactJson.freeze(merged);
            extras = ExactJson.freeze(unknown);
        } catch (JsonContractException failure) {
            return budgetFailure(failure);
        }
        if (!defaulted.isEmpty()) {
            problems.add(SettingsMessages.defaultsApplied(defaulted.size()));
        }
        if (unknown.size() != 0) {
            problems.add(SettingsMessages.unknownPreserved(unknown.size()));
        }
        return success(new BoSettings(holder, values, extras, defaulted, complete), problems);
    }

    /** Atomically replaces one known field, retaining unknown values and other provenance. */
    public static BoSettingsResult withValue(BoSettings base, String key, FrozenJson value) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        BoSettingDescriptor descriptor = BoSettingSchema.forHolder(base.holder()).byKey().get(key);
        if (descriptor == null) {
            return failure(List.of(SettingsMessages.unknownSetting(key)));
        }
        JsonElement replacement = value.toJson();
        if (!valid(descriptor.kind(), replacement)) {
            return failure(List.of(SettingsMessages.valueInvalid(key, descriptor.kind())));
        }
        JsonObject merged = base.toJson().toJson().getAsJsonObject();
        merged.add(key, replacement);
        final FrozenJson complete;
        try {
            complete = ExactJson.freeze(merged);
        } catch (JsonContractException failure) {
            return budgetFailure(failure);
        }
        Map<String, FrozenJson> values = new LinkedHashMap<>(base.values());
        values.put(key, value);
        Set<String> defaulted = new LinkedHashSet<>(base.defaultedKeys());
        defaulted.remove(key);
        // The immutable extras are unchanged; count from the already certified merged tree.
        int unknownCount = merged.size() - values.size();
        List<Problem> problems = unknownCount == 0 ? List.of() : List.of(SettingsMessages.unknownPreserved(unknownCount));
        return success(new BoSettings(base.holder(), values, base.extras(), defaulted, complete), problems);
    }

    private static boolean valid(ValueKind kind, JsonElement value) {
        if (!value.isJsonPrimitive()) {
            return false;
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        return switch (kind) {
            case STRING -> primitive.isString();
            case BOOLEAN -> primitive.isBoolean();
            case INT32 -> primitive.isNumber() && int32(primitive.getAsBigDecimal());
            case FLOAT32 -> primitive.isNumber() && Float.isFinite(primitive.getAsBigDecimal().floatValue());
        };
    }

    private static boolean int32(BigDecimal value) {
        try {
            value.intValueExact();
            return true;
        } catch (ArithmeticException invalid) {
            return false;
        }
    }

    private static BoSettingsResult budgetFailure(JsonContractException failure) {
        // Frozen inputs and fixed defaults only permit a budget failure at this boundary.
        if (!"LIMIT_EXCEEDED".equals(failure.code())) {
            throw failure;
        }
        return failure(List.of(SettingsMessages.encodingBudget()));
    }

    private static BoSettingsResult failure(List<Problem> problems) {
        return new BoSettingsResult(Optional.empty(), problems);
    }

    private static BoSettingsResult success(BoSettings settings, List<Problem> problems) {
        return new BoSettingsResult(Optional.of(settings), problems);
    }
}
