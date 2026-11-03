package net.ptcrys.blockoffensive.editor.legacy;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.codec.JsonContractException;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/** Bounded, read-only inspection of explicitly selected legacy holders, without runtime codecs. */
public final class BoLegacyImporter {

    private BoLegacyImporter() {}

    public static BoLegacyInspection inspect(BoLegacySource.Holder holder, byte[] definition,
                                             Optional<byte[]> cfg) {
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(cfg, "cfg");
        List<Problem> problems = new ArrayList<>();
        // Both budgets precede every source copy, digest, decoder and parser.
        if (definition.length > ExactJson.MAX_UTF8_BYTES) {
            problems.add(LegacyMessages.inputBytes("definition", definition.length, ExactJson.MAX_UTF8_BYTES));
        }
        if (cfg.isPresent() && cfg.orElseThrow().length > ExactJson.MAX_UTF8_BYTES) {
            problems.add(LegacyMessages.inputBytes("cfg", cfg.orElseThrow().length, ExactJson.MAX_UTF8_BYTES));
        }
        if (!problems.isEmpty()) return new BoLegacyInspection(Optional.empty(), Optional.empty(), problems);

        BoLegacySource source = new BoLegacySource(holder, definition, cfg);
        ExactJson.FrozenJson envelope = parse("definition", source.definitionContent(), problems);
        ExactJson.FrozenJson settings = null;
        if (source.cfgContent().isPresent()) {
            settings = parse("cfg", source.cfgContent().orElseThrow(), problems);
        } else {
            problems.add(LegacyMessages.missingCfg());
        }
        if (!problems.isEmpty()) return unreadable(source, problems);

        try {
            JsonObject wrapped = object(envelope.toJson(), "");
            int version = wrapped.has("version") ? int32(wrapped.get("version"), "/version") : 0;
            if (version != 1) {
                problems.add(LegacyMessages.unsupportedVersion(version));
                return unreadable(source, problems);
            }
            String rootPath = wrapped.has("data") ? "/data" : "";
            JsonElement selected = wrapped.has("data") ? wrapped.get("data") : wrapped;
            JsonObject root = object(selected, rootPath);
            String mapName = string(root.get("mapName"), rootPath + "/mapName");
            if (mapName.getBytes(StandardCharsets.UTF_8).length > 512) {
                throw invalid(rootPath + "/mapName", "NAME_BYTES");
            }
            String dimension = string(root.get("serverLevel"), rootPath + "/serverLevel");
            EditorId dimensionId;
            try {
                dimensionId = EditorId.parse(dimension);
            } catch (IllegalArgumentException malformedIdentity) {
                throw invalid(rootPath + "/serverLevel", "NAMESPACED_ID");
            }
            JsonObject area = object(root.get("mapArea"), rootPath + "/mapArea");
            IntPosition first = position(area, "Position1", rootPath + "/mapArea");
            IntPosition second = position(area, "Position2", rootPath + "/mapArea");
            object(root.get("capabilities"), rootPath + "/capabilities");
            JsonObject teams = object(root.get("teams"), rootPath + "/teams");
            for (String team : new TreeSet<>(teams.keySet())) {
                String teamPath = rootPath + "/teams/" + escape(team);
                JsonObject wrapper = object(teams.get(team), teamPath);
                object(wrapper.get("capabilities"), teamPath + "/capabilities");
            }
            if (!settings.toJson().isJsonObject()) {
                problems.add(LegacyMessages.fieldInvalid("cfg", "", "OBJECT"));
                return unreadable(source, problems);
            }
            ExactJson.FrozenJson frozenRoot = rootPath.isEmpty() ? envelope : ExactJson.freeze(root);
            BoLegacyPreview preview = new BoLegacyPreview(holder, mapName, dimensionId,
                    new BoxCorners(first, second), envelope, frozenRoot, settings);
            problems.add(LegacyMessages.semanticReviewRequired());
            return new BoLegacyInspection(Optional.of(source), Optional.of(preview), problems);
        } catch (FieldFailure invalidField) {
            problems.add(invalidField.problem);
            return unreadable(source, problems);
        }
    }

    private static ExactJson.FrozenJson parse(String label, byte[] bytes, List<Problem> problems) {
        final String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException malformedUtf8) {
            problems.add(LegacyMessages.invalidUtf8(label));
            return null;
        }
        try {
            return ExactJson.parse(text);
        } catch (JsonContractException malformedJson) {
            problems.add(LegacyMessages.invalidJson(label, malformedJson.code(), malformedJson.path()));
            return null;
        }
    }

    private static BoLegacyInspection unreadable(BoLegacySource source, List<Problem> problems) {
        return new BoLegacyInspection(Optional.of(source), Optional.empty(), problems);
    }

    private static JsonObject object(JsonElement value, String pointer) {
        if (value == null || !value.isJsonObject()) throw invalid(pointer, "OBJECT");
        return value.getAsJsonObject();
    }

    private static String string(JsonElement value, String pointer) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw invalid(pointer, "STRING");
        }
        return value.getAsString();
    }

    private static int int32(JsonElement value, String pointer) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw invalid(pointer, "INT32");
        }
        try {
            // intValueExact rejects fractional/overflowing exponents without exponent-sized integers.
            return new BigDecimal(value.getAsString()).intValueExact();
        } catch (NumberFormatException | ArithmeticException outOfRange) {
            throw invalid(pointer, "INT32");
        }
    }

    private static IntPosition position(JsonObject area, String name, String pointer) {
        if (!area.has(name)) return new IntPosition(0, 0, 0);
        JsonElement value = area.get(name);
        String path = pointer + '/' + name;
        if (!value.isJsonArray() || value.getAsJsonArray().size() != 3) throw invalid(path, "TRIPLE_INT32");
        var coordinates = value.getAsJsonArray();
        return new IntPosition(int32(coordinates.get(0), path + "/0"),
                int32(coordinates.get(1), path + "/1"), int32(coordinates.get(2), path + "/2"));
    }

    private static String escape(String segment) {
        return segment.replace("~", "~0").replace("/", "~1");
    }

    private static FieldFailure invalid(String pointer, String expected) {
        return new FieldFailure(LegacyMessages.fieldInvalid("definition", pointer, expected));
    }

    /** Internal control flow for the single, ordered structural error, never a catch-all. */
    private static final class FieldFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;
        private final Problem problem;

        FieldFailure(Problem problem) {
            this.problem = problem;
        }
    }
}
