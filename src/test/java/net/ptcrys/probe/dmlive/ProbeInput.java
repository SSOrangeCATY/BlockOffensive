package net.ptcrys.probe.dmlive;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Fixed authenticated references; never opens source-world paths from manifest provenance. */
final class ProbeInput {
    private static final Path ROOT = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q54/host-runs");
    final Path game;
    final Path attempt;
    final JsonObject manifest;
    final JsonObject definition;
    final JsonObject config;
    final String manifestSha;
    private final long processId = ProcessHandle.current().pid();
    private final String processStartedAt = ProcessHandle.current().info().startInstant()
            .orElseThrow(() -> new IllegalStateException("Process start identity unavailable")).toString();

    ProbeInput(Path supplied) throws IOException {
        require(Boolean.getBoolean("q54.probe.enabled"), "Explicit Q54 enable switch required");
        rejectInjection();
        require(!Boolean.parseBoolean(System.getProperty("mcagent.testMode", "true")), "testMode must be false");
        // FML may supply a relative path; absolute resolution occurs before the exact boundary check.
        for (Path part : supplied) require(!part.toString().equals(".."), "Parent traversal refused");
        game = supplied.toAbsolutePath().normalize();
        require(game.startsWith(ROOT) && game.getNameCount() == ROOT.getNameCount() + 2
                && game.getFileName().toString().equals("game"), "Wrong game boundary");
        directory(game);
        attempt = game.getParent();
        regular(attempt.resolve("run.started"));
        require(!Files.exists(attempt.resolve("movement-stopped.json"), LinkOption.NOFOLLOW_LINKS), "Preexisting movement stop signal refused");
        try (var files = Files.list(attempt)) {
            require(files.noneMatch(p -> p.getFileName().toString().startsWith("q54-")), "Prior probe outputs refused");
        }
        Path input = attempt.resolve("input-manifest.json");
        manifest = json(input);
        manifestSha = sha(input);
        String schema = string(manifest, "schema");
        boolean reopen = schema.equals("Q54_DM_REOPEN_INPUT_V1");
        require(reopen || schema.equals("Q54_DM_LIVE_INPUT_V1"), "Wrong input schema");
        require(absolute(manifest.get("gameDirectory").getAsString()).equals(game), "Manifest gameDirectory mismatch");
        require(manifest.get("worldFolder").getAsString().equals("Dev"), "Wrong worldFolder");
        require(manifest.get("levelName").getAsString().equals("testWolrd"), "Wrong LevelName");
        require(manifest.get("mapName").getAsString().equals("test"), "Wrong mapName");
        Set<Path> paths = new HashSet<>();
        Map<Path, JsonObject> startup = new HashMap<>();
        for (JsonElement value : manifest.getAsJsonArray("files")) {
            JsonObject entry = value.getAsJsonObject();
            Path path = relative(game, entry.get("path").getAsString());
            require(paths.add(path), "Duplicate input path");
            startup.put(path, entry);
            require(entry.get("bytes").getAsLong() >= 0, "Negative input byte count");
            require(entry.get("sha256").getAsString().matches("[0-9a-f]{64}"), "Invalid startup SHA");
            require(!entry.get("source").getAsString().isBlank(), "Missing provenance");
            // Validate identity/path regularity, never rehash mutable world bytes after game launch.
            regular(path);
        }
        require(paths.contains(game.resolve("fpsmatch/testWolrd/CSDeathMatchMaps/test.json"))
                && paths.contains(game.resolve("fpsmatch/testWolrd/CSDeathMatchMaps/test.cfg"))
                && paths.contains(game.resolve("fpsmatch/config.json")), "Required startup entries absent");
        definition = reference("definition", "expected/definition.json");
        config = reference("config", "expected/config.cfg");
        if (reopen) authenticateReopen(startup);
        if (!reopen) for (String key : new String[] {"definition", "config"}) {
            String target = key.equals("definition") ? "fpsmatch/testWolrd/CSDeathMatchMaps/test.json" : "fpsmatch/testWolrd/CSDeathMatchMaps/test.cfg";
            JsonObject expected = manifest.getAsJsonObject("expected").getAsJsonObject(key);
            boolean matched = false;
            for (JsonElement value : manifest.getAsJsonArray("files")) {
                JsonObject entry = value.getAsJsonObject();
                if (entry.get("path").getAsString().equals(target)) matched = entry.get("sha256").equals(expected.get("sha256")) && entry.get("bytes").getAsLong() == expected.get("bytes").getAsLong();
            }
            require(matched, "Startup definition/config reference mismatch: " + key);
        }
        JsonObject global = json(game.resolve("fpsmatch/config.json"));
        require(absolute(global.get("globalDataPath").getAsString()).equals(game.resolve("fpsmatch/global")), "External globalDataPath refused");
        directory(game.resolve("saves/Dev"));
    }

    private void authenticateReopen(Map<Path, JsonObject> startup) throws IOException {
        JsonObject reopen = manifest.getAsJsonObject("reopen");
        require(reopen.keySet().equals(Set.of("previousAttempt", "previousProcessId", "previousProcessStartedAt", "stoppedManifest")),
                "Wrong reopen field set");
        String previousAttempt = string(reopen, "previousAttempt");
        require(previousAttempt.matches("[A-Za-z0-9-]+")
                && !previousAttempt.equalsIgnoreCase(attempt.getFileName().toString()), "Invalid previous attempt");
        long previousPid = integer(reopen, "previousProcessId");
        require(previousPid > 0, "Invalid previous process ID");
        String previousStart = string(reopen, "previousProcessStartedAt");
        require(!previousStart.isBlank(), "Missing previous process start");
        Instant previousStartInstant = Instant.parse(previousStart);
        require(previousPid != processId || !previousStartInstant.equals(Instant.parse(processStartedAt)), "Same process reopen refused");
        JsonObject stoppedReference = reopen.getAsJsonObject("stoppedManifest");
        require(string(stoppedReference, "path").equals("previous/stopped-manifest.json"), "Stopped reference path must be fixed");
        Path stoppedPath = relative(attempt, "previous/stopped-manifest.json");
        authenticateFile(stoppedPath, stoppedReference);
        JsonObject stopped = json(stoppedPath);
        require(string(stopped, "schema").equals("Q54_DM_STOPPED_V1"), "Wrong stopped schema");
        require(string(stopped, "attempt").equals(previousAttempt), "Stopped attempt mismatch");
        require(integer(stopped, "processId") == previousPid, "Stopped process mismatch");
        require(string(stopped, "processStartedAt").equals(previousStart), "Stopped process start mismatch");
        String sourceSha = string(manifest, "sourceInputManifestSha256");
        require(sourceSha.matches("[0-9a-f]{64}")
                && sourceSha.equals(string(stopped, "inputManifestSha256")), "Stopped input manifest mismatch");
        Path previousInputPath = relative(attempt, "previous/input-manifest.json");
        JsonObject previousInputEvidence = null;
        for (JsonElement value : stopped.getAsJsonArray("evidence")) {
            JsonObject entry = value.getAsJsonObject();
            if (string(entry, "path").equals("input-manifest.json")) {
                require(previousInputEvidence == null, "Duplicate stopped input manifest evidence");
                previousInputEvidence = entry;
            }
        }
        require(previousInputEvidence != null, "Stopped input manifest evidence absent");
        require(sourceSha.equals(string(previousInputEvidence, "sha256")), "Stopped input evidence SHA mismatch");
        authenticateFile(previousInputPath, previousInputEvidence);
        JsonObject previousInput = json(previousInputPath);
        String previousSchema = string(previousInput, "schema");
        require(previousSchema.equals("Q54_DM_LIVE_INPUT_V1") || previousSchema.equals("Q54_DM_REOPEN_INPUT_V1"), "Wrong previous input schema");
        require(absolute(string(previousInput, "gameDirectory")).equals(ROOT.resolve(previousAttempt).resolve("game")),
                "Previous gameDirectory mismatch");
        require(manifest.getAsJsonObject("expected").equals(previousInput.getAsJsonObject("expected")), "Reopen expected reference changed");
        for (String key : new String[] {"sourceWorldManifestSha256", "workingCopyManifestSha256", "q53ManifestSha256"}) {
            String expectedSha = string(previousInput, key);
            require(expectedSha.matches("[0-9a-f]{64}") && expectedSha.equals(string(manifest, key)), "Reopen provenance mismatch: " + key);
        }
        Map<Path, JsonObject> previous = new HashMap<>();
        for (JsonElement value : stopped.getAsJsonArray("files")) {
            JsonObject entry = value.getAsJsonObject();
            Path path = relative(game, string(entry, "path"));
            require((path.startsWith(game.resolve("saves/Dev")) && !path.equals(game.resolve("saves/Dev")))
                    || (path.startsWith(game.resolve("fpsmatch")) && !path.equals(game.resolve("fpsmatch"))),
                    "Stopped file outside permitted subtrees");
            require(previous.put(path, entry) == null, "Duplicate stopped path");
            require(integer(entry, "bytes") >= 0 && string(entry, "sha256").matches("[0-9a-f]{64}"), "Invalid stopped file identity");
        }
        require(previous.keySet().equals(startup.keySet()), "Reopen file set mismatch");
        Path globalConfig = game.resolve("fpsmatch/config.json");
        for (Map.Entry<Path, JsonObject> row : startup.entrySet()) {
            JsonObject entry = row.getValue();
            require(integer(entry, "bytes") >= 0, "Invalid reopen input byte count");
            if (!row.getKey().equals(globalConfig)) {
                JsonObject source = previous.get(row.getKey());
                require(integer(entry, "bytes") == integer(source, "bytes")
                        && string(entry, "sha256").equals(string(source, "sha256")), "Reopen file identity mismatch: " + row.getKey());
            }
        }
        Path previousConfig = relative(attempt, "previous/config.json");
        authenticateFile(previousConfig, previous.get(globalConfig));
        authenticateFile(globalConfig, startup.get(globalConfig));
        isolatedGlobal(previousConfig, ROOT.resolve(previousAttempt).resolve("game/fpsmatch/global"));
        isolatedGlobal(globalConfig, game.resolve("fpsmatch/global"));
    }

    private static long integer(JsonObject object, String key) {
        JsonElement value = object.get(key);
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(), "Integer required: " + key);
        return value.getAsBigDecimal().longValueExact();
    }

    private static void authenticateFile(Path path, JsonObject entry) throws IOException {
        require(Files.size(regular(path)) == integer(entry, "bytes"), "Authenticated byte count mismatch: " + path);
        String expectedSha = string(entry, "sha256");
        require(expectedSha.matches("[0-9a-f]{64}") && sha(path).equals(expectedSha), "Authenticated SHA mismatch: " + path);
    }

    private static void isolatedGlobal(Path path, Path expected) throws IOException {
        require(Files.size(regular(path)) <= 2_000_000, "Global config exceeds bound");
        try (JsonReader reader = new JsonReader(Files.newBufferedReader(path, StandardCharsets.UTF_8))) {
            reader.setLenient(false);
            reader.beginObject();
            require(reader.hasNext() && reader.nextName().equals("globalDataPath"), "Only globalDataPath permitted");
            require(reader.peek() == JsonToken.STRING, "String globalDataPath required");
            require(absolute(reader.nextString()).equals(expected), "External globalDataPath refused");
            require(!reader.hasNext(), "Additional or duplicate global config field refused");
            reader.endObject();
            require(reader.peek() == JsonToken.END_DOCUMENT, "Trailing global config content refused");
        }
    }

    private JsonObject reference(String key, String fixed) throws IOException {
        JsonObject entry = manifest.getAsJsonObject("expected").getAsJsonObject(key);
        require(entry.get("path").getAsString().equals(fixed), "Reference path must be fixed");
        Path path = relative(attempt, fixed);
        require(Files.size(regular(path)) == entry.get("bytes").getAsLong(), "Reference byte count mismatch: " + key);
        require(sha(path).equals(entry.get("sha256").getAsString()), "Reference SHA mismatch: " + key);
        return json(path);
    }

    boolean movementStopExists() {
        return Files.exists(attempt.resolve("movement-stopped.json"), LinkOption.NOFOLLOW_LINKS);
    }

    MovementStopped readMovementStopped(UUID uuid) throws IOException {
        Path path = regular(attempt.resolve("movement-stopped.json"));
        require(Files.size(path) <= 2_000_000, "Movement stop signal exceeds bound");
        byte[] bytes = Files.readAllBytes(path);
        require(bytes.length <= 2_000_000, "Movement stop signal exceeds bound");
        JsonObject signal = new JsonObject();
        try (JsonReader reader = new JsonReader(new StringReader(new String(bytes, StandardCharsets.UTF_8)))) {
            reader.setLenient(false);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                require(!signal.has(key), "Duplicate movement stop field: " + key);
                if (key.equals("processId")) {
                    require(reader.peek() == JsonToken.NUMBER, "Numeric processId required");
                    signal.addProperty(key, new BigDecimal(reader.nextString()));
                } else {
                    require(reader.peek() == JsonToken.STRING, "String movement stop field required: " + key);
                    signal.addProperty(key, reader.nextString());
                }
            }
            reader.endObject();
            require(reader.peek() == JsonToken.END_DOCUMENT, "Trailing movement stop content refused");
        }
        require(signal.keySet().equals(Set.of("schema", "inputManifestSha256", "processId", "processStartedAt", "uuid",
                "moveRequestSha256", "moveResponseSha256", "stopRequestSha256", "stopResponseSha256")), "Wrong movement stop field set");
        require(string(signal, "schema").equals("Q54_DM_MOVEMENT_STOPPED_V1"), "Wrong movement stop schema");
        require(string(signal, "inputManifestSha256").equals(manifestSha), "Movement stop manifest mismatch");
        JsonElement pid = signal.get("processId");
        require(pid.isJsonPrimitive() && pid.getAsJsonPrimitive().isNumber()
                && pid.getAsBigDecimal().compareTo(BigDecimal.valueOf(processId)) == 0, "Movement stop process mismatch");
        require(string(signal, "processStartedAt").equals(processStartedAt), "Movement stop process start mismatch");
        require(string(signal, "uuid").equals(uuid.toString()), "Movement stop player mismatch");
        String[] keys = {"moveRequestSha256", "moveResponseSha256", "stopRequestSha256", "stopResponseSha256"};
        String[] names = {"cli-move-requests.ndjson", "cli-move.ndjson", "cli-stop-requests.ndjson", "cli-stop.ndjson"};
        for (int i = 0; i < keys.length; i++) {
            String expected = string(signal, keys[i]);
            require(expected.matches("[0-9a-f]{64}"), "Invalid movement stop SHA: " + keys[i]);
            Path source = regular(attempt.resolve(names[i]));
            require(Files.size(source) <= 65_536, "Movement control evidence exceeds 65536-byte bound");
            require(sha(source).equals(expected), "Movement control evidence SHA mismatch: " + names[i]);
        }
        return new MovementStopped(signal, sha(new ByteArrayInputStream(bytes)));
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(), "String required: " + key);
        return value.getAsString();
    }

    record MovementStopped(JsonObject signal, String sha256) { }

    static void rejectInjection() {
        for (String name : new String[] {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"}) {
            require(System.getenv(name) == null || System.getenv(name).isEmpty(), "JVM injection environment: " + name);
        }
        System.getProperties().forEach((key, value) -> {
            if (key.toString().startsWith("fpsmatch.storage.jdbc.")) require(value.toString().isBlank(), "JDBC property refused: " + key);
        });
    }

    static Path absolute(String raw) throws IOException {
        Path p = Path.of(raw);
        require(p.isAbsolute(), "Absolute path required");
        for (Path part : p) require(!part.toString().equals("..") && !part.toString().equals("."), "Traversal refused");
        require(p.equals(p.normalize()), "Canonical path required");
        return p;
    }

    static Path relative(Path base, String raw) {
        Path p = Path.of(raw);
        require(!p.isAbsolute() && !raw.isBlank(), "Relative input path required");
        for (Path part : p) require(!part.toString().equals("..") && !part.toString().equals("."), "Relative traversal refused");
        Path resolved = base.resolve(p).normalize();
        require(resolved.startsWith(base), "Path escape refused");
        return resolved;
    }

    static void directory(Path path) throws IOException {
        Path component = path.getRoot();
        for (Path part : path) {
            component = component.resolve(part);
            BasicFileAttributes a = Files.readAttributes(component, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            require(a.isDirectory() && !a.isSymbolicLink() && !a.isOther(), "Nonregular directory: " + component);
        }
    }

    static Path regular(Path path) throws IOException {
        directory(path.getParent());
        BasicFileAttributes a = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        require(a.isRegularFile() && !a.isSymbolicLink() && !a.isOther(), "Nonregular file: " + path);
        return path;
    }

    static JsonObject json(Path path) throws IOException {
        require(Files.size(regular(path)) <= 2_000_000, "JSON input exceeds bound");
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static String sha(Path path) throws IOException {
        try (InputStream stream = Files.newInputStream(regular(path))) { return sha(stream); }
    }

    static String sha(InputStream stream) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int length;
            while ((length = stream.read(buffer)) != -1) digest.update(buffer, 0, length);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    void write(String name, JsonObject data) throws IOException {
        require(name.matches("q54-[a-z-]+\\.json"), "Invalid output name");
        data.addProperty("processId", processId);
        data.addProperty("processStartedAt", processStartedAt);
        String json = data.toString();
        require(json.length() <= 1_000_000, "Snapshot exceeds bound");
        directory(attempt);
        Files.writeString(attempt.resolve(name), json + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    static void compare(JsonElement expected, JsonElement actual, String pointer) {
        if (expected.isJsonObject() && actual.isJsonObject()) {
            JsonObject e = expected.getAsJsonObject();
            JsonObject a = actual.getAsJsonObject();
            if (!e.keySet().equals(a.keySet())) difference(pointer, expected, actual);
            for (String key : e.keySet()) compare(e.get(key), a.get(key), pointer + "/" + key.replace("~", "~0").replace("/", "~1"));
        } else if (expected.isJsonArray() && actual.isJsonArray()) {
            if (expected.getAsJsonArray().size() != actual.getAsJsonArray().size()) difference(pointer, expected, actual);
            for (int i = 0; i < expected.getAsJsonArray().size(); i++) compare(expected.getAsJsonArray().get(i), actual.getAsJsonArray().get(i), pointer + "/" + i);
        } else if (expected.isJsonPrimitive() && actual.isJsonPrimitive()
                && expected.getAsJsonPrimitive().isNumber() && actual.getAsJsonPrimitive().isNumber()) {
            // Only encoded spawn angles pass through Codec.FLOAT. Exact float32 value, no epsilon.
            boolean angle = pointer.matches("/definition/teams/(ct|t|spectator)/capabilities/SpawnPointCapability/[0-9]+/(Pitch|Yaw)");
            if (angle) {
                if (Float.compare(expected.getAsFloat(), actual.getAsFloat()) != 0) difference(pointer, expected, actual);
                BigDecimal encoded = new BigDecimal(Float.toString(expected.getAsFloat()));
                if (encoded.compareTo(actual.getAsBigDecimal()) != 0) difference(pointer, expected, actual);
            } else if (expected.getAsBigDecimal().compareTo(actual.getAsBigDecimal()) != 0) difference(pointer, expected, actual);
        } else if (!expected.equals(actual)) difference(pointer, expected, actual);
    }

    private static void difference(String pointer, JsonElement expected, JsonElement actual) {
        throw new IllegalStateException("JSON difference at " + pointer + "; expected=" + bounded(expected) + "; actual=" + bounded(actual));
    }

    private static String bounded(JsonElement value) { String s = value.toString(); return s.length() <= 1200 ? s : s.substring(0, 1200) + "...[truncated]"; }
    static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
