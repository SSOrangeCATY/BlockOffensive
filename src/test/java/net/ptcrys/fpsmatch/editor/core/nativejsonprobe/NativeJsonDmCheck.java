package net.ptcrys.fpsmatch.editor.core.nativejsonprobe;

import com.google.gson.GsonBuilder;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.host.v1201.runtime.BoDmSavedRuntimeAdapter;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoder;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoding;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.item.NativeItemCatalog;
import net.ptcrys.fpsmatch.editor.core.session.DocumentTypeCatalog;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.LoadedProject;
import net.ptcrys.fpsmatch.editor.core.session.PreparedRuntime;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceValidationCancelledException;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Actual-registry saved-project acceptance and protected Q52 fixture negative chain. */
final class NativeJsonDmCheck {
    private static final UUID DOCUMENT = UUID.fromString("a77b5f91-1b16-47b7-9bb6-4821082b148d");
    private static final UUID SEED = UUID.fromString("cfce6f53-55da-4aa4-aad5-8b7e21fc8811");
    private static final EditorId ROLE = EditorId.parse("fpsmatch:item");
    private NativeJsonDmCheck() { }

    static Map<String, Object> run(ExtensionRegistry registry, Path game) throws Exception {
        Path output = ProbePaths.outputDirectory(game.toAbsolutePath().normalize());
        Path fixture = ProbePaths.fixture();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("fixture", fixture.toString());
        report.put("source", "reopened ProjectSession.source().saved() descriptor and documentBytes, never dirty draft");
        report.put("worldEntered", false);
        report.put("installationAttempted", false);
        Map<String, String> before = hashes(fixture);
        try {
            Map<String, Object> negative = protectedNegative(registry);
            report.put("q52ProtectedNegative", negative);
            require("EXPECTED_PROTECTED".equals(negative.get("phase")), "Q52 fixture must truthfully preserve its version protection");
            Path project = ProbePaths.projectOutput(game);
            report.put("project", project.toString());
            UUID savedCommit = createSaved(registry, fixture, project);
            report.put("confirmedSaveCommit", savedCommit.toString());
            try (LocalProjectStore store = LocalProjectStore.open(project)) {
                LocalProjectAccess access = new LocalProjectAccess(store);
                try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 8)) {
                    report.put("reopen", "new store and session, same client owner thread and JVM");
                    report.put("protectedMode", session.protectedMode());
                    report.put("problems", diagnostics(session));
                    require(!session.protectedMode(), "actual-registry newly saved project must reopen unprotected");
                    require(session.source().saved().commitId().equals(savedCommit), "fresh reopen exact CONFIRMED save");
                    // Deliberately dirty the draft; encoding below must still consume source.saved bytes.
                    var draft = session.find(DOCUMENT, ObjectGraph.class).orElseThrow();
                    draft.edit(draft.view().token(), new TextContent.Message("probe.unsaved", List.of()),
                            graph -> dirtyGraph(registry, graph));
                    require(draft.hasUnpublishedChanges(), "reopened draft deliberately dirty");
                    encodeSaved(registry, access, session, store, output, report);
                }
            }
        } catch (Exception | Error failure) {
            report.put("phase", "FAILED");
            report.put("failure", failure.getClass().getName() + ": " + failure.getMessage());
            failure.printStackTrace(System.err);
        } finally {
            Map<String, String> after = hashes(fixture);
            report.put("fixtureBeforeSha256", before);
            report.put("fixtureAfterSha256", after);
            report.put("fixtureUnchanged", before.equals(after));
            if (!before.equals(after)) report.put("phase", "FAILED_SOURCE_CHANGED");
            writeJson(output, "report.json", report);
        }
        return report;
    }

    private static Map<String, Object> protectedNegative(ExtensionRegistry registry) throws Exception {
        ProbePaths.existingDirectories(ProbePaths.PROJECT);
        require(Files.isRegularFile(ProbePaths.PROJECT.resolve(".editor.lock"), LinkOption.NOFOLLOW_LINKS),
                "copied Q52 project must already have its lock file");
        try (LocalProjectStore store = LocalProjectStore.open(ProbePaths.PROJECT)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 8)) {
                Map<String, String> actualModules = new TreeMap<>();
                registry.metadata().modules().forEach((id, spec) -> actualModules.put(id.toString(), spec.buildVersion()));
                Map<String, Object> report = new LinkedHashMap<>();
                report.put("project", ProbePaths.PROJECT.toString());
                report.put("commit", session.source().saved().commitId().toString());
                report.put("savedModules", session.source().saved().state().modules());
                report.put("actualModules", actualModules);
                report.put("protectedMode", session.protectedMode());
                report.put("problems", diagnostics(session));
                report.put("encodedItems", 0);
                report.put("metadataModified", false);
                boolean versionProtected = session.protectedMode() && session.problems().stream().anyMatch(problem ->
                        problem.code().toString().equals("editor:runtime/module_version_mismatch"));
                report.put("phase", versionProtected ? "EXPECTED_PROTECTED" : "UNEXPECTED_PROTECTION_STATE");
                return report;
            }
        }
    }

    private static UUID createSaved(ExtensionRegistry registry, Path fixture, Path project) throws Exception {
        Path legacy = fixture.resolve("CSDeathMatchMaps");
        ProbePaths.existingDirectories(legacy);
        var conversion = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                Files.readAllBytes(legacy.resolve("test.json")), Files.readAllBytes(legacy.resolve("test.cfg")), Map.of(), SEED);
        require(conversion.convertible(), "captured DM converts under actual frozen registry");
        ObjectGraph graph = conversion.graph().orElseThrow();
        require(graph.nodes().stream().filter(node -> node.valueRole().equals(ROLE)).count() == 50,
                "captured DM has fifty item values before legal save");
        try (LocalProjectStore store = LocalProjectStore.create(project)) {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Q53 actual-registry DM",
                    Map.of(), Map.of(), Map.of(), null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 8)) {
                require(!session.protectedMode(), "new isolated project open");
                var document = session.createWithValue(DOCUMENT, BoMapValues.DM_DOCUMENT, ObjectGraph.class,
                        "Captured DM through actual registry", graph);
                var prepared = access.prepare(session.captureSave(Set.of(DOCUMENT)));
                UUID request = session.enqueueSave(prepared);
                var job = session.dispatchSave().orElseThrow().job().orElseThrow();
                var result = access.publish(job);
                require(result.outcome() == SaveResult.Outcome.CONFIRMED && session.completeSave(job, result)
                        && !document.hasUnpublishedChanges(), "actual-registry project save CONFIRMED");
                require(store.load().commitId().equals(request), "published save exact request identity");
                return request;
            }
        }
    }

    private static void encodeSaved(ExtensionRegistry registry, LocalProjectAccess access,
            ProjectSession session, LocalProjectStore store,
            Path output, Map<String, Object> report) throws Exception {
        var source = session.source();
        var saved = source.saved();
        report.put("savedModules", saved.state().modules());
        var entry = saved.state().documents().get(DOCUMENT);
        require(entry != null, "exact newly saved imported DM document exists");
        var type = DocumentTypeCatalog.activate(registry).find(EditorId.parse(entry.typeId())).orElseThrow();
        require(type.owner().toString().equals(entry.ownerModule()), "saved owner matches actual registered document type");
        byte[] savedBytes = source.documentBytes(DOCUMENT);
        ObjectGraph graph = ObjectGraph.class.cast(type.decode(EditorId.parse(entry.codecId()),
                entry.schemaVersion(), savedBytes));
        require(!((BoMapRoot) graph.nodes().stream().filter(node -> node.id().equals(graph.rootId())).findFirst().orElseThrow()
                .value().content()).name().equals("q53_unsaved_do_not_encode"), "decoded saved root excludes dirty draft edit");
        report.put("dirtyDraftIgnored", true);
        Map<UUID, ExactJson.FrozenJson> nativeItems = new LinkedHashMap<>();
        Map<UUID, ExactJson.FrozenJson> pureItems = new LinkedHashMap<>();
        List<Map<String, Object>> observations = new ArrayList<>();
        ExactJson.FrozenJson pureAir = ExactJson.parse("{\"id\":\"minecraft:air\",\"Count\":0}");
        try (NativeItemCatalog catalog = NativeItemCatalog.activate(registry, ROLE)) {
            for (ObjectNode node : graph.nodes()) {
                if (!node.valueRole().equals(ROLE)) continue;
                require(node.value().typeId().equals(MapDomainValues.EMPTY_ITEM)
                        && node.value().content() == EmptyItem.INSTANCE, "actual saved DM all fifty values are EmptyItem");
                ExactJson.FrozenJson encoded = catalog.encode(node, () -> false);
                nativeItems.put(node.id(), encoded);
                pureItems.put(node.id(), pureAir);
                // Independent real codec bytes and native body observations, not fake air certification.
                ItemStack created = catalog.create(node, () -> false);
                ItemStack parsed = null;
                try {
                    CompoundTag nativeSaved = created.save(new CompoundTag()).copy();
                    var direct = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, created).getOrThrow(false, ignored -> { });
                    ExactJson.FrozenJson directFrozen = ExactJson.freeze(direct);
                    parsed = ItemStack.CODEC.parse(JsonOps.INSTANCE, encoded.toJson()).getOrThrow(false, ignored -> { });
                    require(encoded.equals(directFrozen) || encoded.toJson().equals(directFrozen.toJson()),
                            "catalog output equals independent actual ItemStack codec");
                    require(created.isEmpty() && created.getCount() == 0 && created.getTag() == null
                            && parsed.isEmpty() && parsed.getCount() == 0 && parsed.getTag() == null
                            && created.getItem() == parsed.getItem() && nativeSaved.equals(parsed.save(new CompoundTag())),
                            "complete real empty body and native saved NBT preserved");
                    observations.add(Map.of("uuid", node.id().toString(), "type", node.value().typeId().toString(),
                            "empty", created.isEmpty(), "count", created.getCount(), "tag", "absent",
                            "nativeSaved", nativeSaved.toString(), "codecJson", direct,
                            "certifiedJson", encoded.toJson()));
                } finally {
                    try { if (created != ItemStack.EMPTY) created.invalidateCaps(); }
                    finally { if (parsed != null && parsed != ItemStack.EMPTY && parsed != created) parsed.invalidateCaps(); }
                }
            }
        }
        require(nativeItems.size() == 50 && observations.size() == 50, "all fifty item UUIDs certified through catalog.encode");
        var nativeEncoding = BoDmRuntimeEncoder.encode(registry, graph, nativeItems);
        var pureEncoding = BoDmRuntimeEncoder.encode(registry, graph, pureItems);
        require(Arrays.equals(nativeEncoding.definitionBytes(), pureEncoding.definitionBytes())
                && Arrays.equals(nativeEncoding.configBytes(), pureEncoding.configBytes()),
                "native mapping runtime definition/CFG bytes equal pure fixture output");
        require(nativeEncoding.listenerDefinitions().isEmpty() && nativeEncoding.requiredListeners().isEmpty(),
                "fixed saved DM has no listener artifacts");
        checkPreparedRuntime(registry, access, session, store, savedBytes, nativeEncoding, report);
        ProbePaths.write(output, "definition.json", nativeEncoding.definitionBytes());
        ProbePaths.write(output, "config.cfg", nativeEncoding.configBytes());
        ProbePaths.write(output, "pure-definition.json", pureEncoding.definitionBytes());
        ProbePaths.write(output, "pure-config.cfg", pureEncoding.configBytes());
        writeJson(output, "native-observations.json", observations);
        require(Arrays.equals(savedBytes, source.documentBytes(DOCUMENT)) && saved.equals(store.load()),
                "published source bytes and commit unchanged");
        report.put("phase", "PASS");
        report.put("encodedItems", nativeItems.size());
        report.put("nativeAndPureBytesEqual", true);
        report.put("definitionSha256", sha(nativeEncoding.definitionBytes()));
        report.put("configSha256", sha(nativeEncoding.configBytes()));
        report.put("requiredDimensions", nativeEncoding.requiredDimensions().stream().map(EditorId::toString).toList());
    }

    private static void checkPreparedRuntime(ExtensionRegistry registry, LocalProjectAccess access,
            ProjectSession session, LocalProjectStore store, byte[] savedBytes,
            BoDmRuntimeEncoding expected, Map<String, Object> report) throws Exception {
        Map<String, Object> evidence = new LinkedHashMap<>();
        report.put("preparedRuntime", evidence);
        evidence.put("phase", "RUNNING");
        try {
            var draft = session.find(DOCUMENT, ObjectGraph.class).orElseThrow();
            var draftBefore = draft.view();
            require(draft.hasUnpublishedChanges(), "runtime preparation starts with dirty draft");
            LoadedProject validated = access.readValidated(registry, () -> false);
            require(validated.resourceFailure().isEmpty()
                    && validated.problems().stream().noneMatch(problem -> problem.severity() == Problem.Severity.ERROR),
                    "same-access validated source is healthy");
            require(validated.saved().equals(session.source().saved())
                    && Arrays.equals(savedBytes, validated.documentBytes(DOCUMENT)),
                    "validated source retains exact original saved commit and bytes");
            NativeEncodePoll normalPoll = new NativeEncodePoll(null, false);
            PreparedRuntime<BoDmRuntimeEncoding> prepared = access.prepareValidatedRuntime(validated, registry,
                    DOCUMENT, BoDmSavedRuntimeAdapter.ID, BoDmRuntimeEncoding.class, normalPoll);
            require(normalPoll.nativePolls > 0, "successful production adapter really polls inside native encode");
            checkPrepared(prepared, validated, expected);
            evidence.put("adapterId", prepared.adapterId().toString());
            evidence.put("documentId", prepared.documentId().toString());
            evidence.put("commitId", prepared.source().saved().commitId().toString());
            evidence.put("sourceIdentityPreserved", prepared.source() == validated);
            evidence.put("savedDocumentSha256", sha(savedBytes));
            Map<String, String> modules = new TreeMap<>();
            prepared.runtimeModules().forEach((id, version) -> modules.put(id.toString(), version));
            evidence.put("runtimeModules", modules);
            evidence.put("problems", prepared.problems().stream().map(problem -> Map.of(
                    "severity", problem.severity().toString(), "code", problem.code().toString(),
                    "target", problem.target(), "message", problem.message())).toList());
            evidence.put("definitionSha256", sha(prepared.value().definitionBytes()));
            evidence.put("configSha256", sha(prepared.value().configBytes()));
            evidence.put("listenerSha256", listenerHashes(prepared.value()));
            evidence.put("mapName", prepared.value().mapName());
            evidence.put("dimension", prepared.value().dimension().toString());
            evidence.put("requiredDimensions", prepared.value().requiredDimensions().stream().map(EditorId::toString).toList());
            evidence.put("requiredListeners", prepared.value().requiredListeners());
            evidence.put("allOutputBytesAndRequirementsEqual", true);
            evidence.put("successfulNativePolls", normalPoll.nativePolls);
            evidence.put("successfulNativeStack", normalPoll.firstNativeStack);
            List<Map<String, Object>> failures = new ArrayList<>();
            evidence.put("nativeSupplierFailures", failures);
            nativeFailure(access, registry, validated, "cancel", null, failures);
            nativeFailure(access, registry, validated, "runtime_exception",
                    new IllegalStateException("Q62 native supplier RuntimeException sentinel"), failures);
            nativeFailure(access, registry, validated, "error",
                    new AssertionError("Q62 native supplier AssertionError sentinel"), failures);
            NativeEncodePoll recoveryPoll = new NativeEncodePoll(null, false);
            PreparedRuntime<BoDmRuntimeEncoding> recovery = access.prepareValidatedRuntime(validated, registry,
                    DOCUMENT, BoDmSavedRuntimeAdapter.ID, BoDmRuntimeEncoding.class, recoveryPoll);
            checkPrepared(recovery, validated, expected);
            require(recoveryPoll.nativePolls > 0, "recovery really reaches native encode");
            evidence.put("recoveryNativePolls", recoveryPoll.nativePolls);
            evidence.put("recoveryAllOutputBytesAndRequirementsEqual", true);
            require(session.source().saved().equals(validated.saved()) && validated.saved().equals(store.load())
                    && Arrays.equals(savedBytes, validated.documentBytes(DOCUMENT))
                    && Arrays.equals(savedBytes, session.source().documentBytes(DOCUMENT)),
                    "all preparation attempts preserve saved commit and bytes");
            require(draft.hasUnpublishedChanges() && draftBefore.equals(draft.view()),
                    "all preparation attempts preserve exact original dirty draft view");
            evidence.put("savedCommitAndBytesUnchanged", true);
            evidence.put("dirtyDraftViewUnchanged", true);
            evidence.put("phase", "PASS");
        } catch (Exception | Error failure) {
            evidence.put("phase", "FAILED");
            evidence.put("failure", failure.getClass().getName() + ": " + failure.getMessage());
            throw failure;
        }
    }

    private static void checkPrepared(PreparedRuntime<BoDmRuntimeEncoding> prepared,
            LoadedProject source, BoDmRuntimeEncoding expected) {
        require(prepared.source() == source && prepared.documentId().equals(DOCUMENT)
                && prepared.adapterId().equals(BoDmSavedRuntimeAdapter.ID), "prepared runtime exact source and selection");
        BoDmRuntimeEncoding actual = prepared.value();
        require(Arrays.equals(actual.definitionBytes(), expected.definitionBytes())
                && Arrays.equals(actual.configBytes(), expected.configBytes())
                && actual.mapName().equals(expected.mapName()) && actual.dimension().equals(expected.dimension())
                && actual.requiredDimensions().equals(expected.requiredDimensions())
                && actual.requiredListeners().equals(expected.requiredListeners()),
                "prepared runtime complete definition/CFG/identity/requirements equal direct native encoding");
        Map<String, byte[]> actualListeners = actual.listenerDefinitions();
        Map<String, byte[]> expectedListeners = expected.listenerDefinitions();
        require(actualListeners.keySet().equals(expectedListeners.keySet()), "prepared listener names equal");
        for (String name : expectedListeners.keySet()) {
            require(Arrays.equals(actualListeners.get(name), expectedListeners.get(name)), "prepared listener bytes equal: " + name);
        }
        require(prepared.problems().stream().noneMatch(problem -> problem.severity() == Problem.Severity.ERROR),
                "prepared runtime retains only nonERROR diagnostics");
    }

    private static Map<String, String> listenerHashes(BoDmRuntimeEncoding value) throws Exception {
        Map<String, String> hashes = new TreeMap<>();
        for (var entry : value.listenerDefinitions().entrySet()) hashes.put(entry.getKey(), sha(entry.getValue()));
        return hashes;
    }

    private static void nativeFailure(LocalProjectAccess access, ExtensionRegistry registry, LoadedProject source,
            String kind, Throwable sentinel, List<Map<String, Object>> failures) throws Exception {
        Map<String, Object> evidence = new LinkedHashMap<>();
        failures.add(evidence);
        evidence.put("kind", kind);
        evidence.put("phase", "RUNNING");
        NativeEncodePoll poll = new NativeEncodePoll(sentinel, true);
        PreparedRuntime<BoDmRuntimeEncoding> returned = null;
        Throwable caught = null;
        try {
            returned = access.prepareValidatedRuntime(source, registry, DOCUMENT,
                    BoDmSavedRuntimeAdapter.ID, BoDmRuntimeEncoding.class, poll);
        } catch (Exception | Error failure) {
            caught = failure;
        }
        evidence.put("triggeredInsideNativeEncode", poll.triggered);
        evidence.put("nativePolls", poll.nativePolls);
        evidence.put("originalSupplierPolls", poll.polls);
        evidence.put("triggerStack", poll.firstNativeStack);
        evidence.put("noResult", returned == null);
        evidence.put("caughtType", caught == null ? "none" : caught.getClass().getName());
        if (sentinel != null) evidence.put("originalExceptionIdentityPreserved", caught == sentinel);
        evidence.put("phase", "FAILED");
        require(poll.triggered && poll.nativePolls > 0 && returned == null,
                "failure injected from original supplier inside real NativeItemCatalog.encode with no result: " + kind);
        if (sentinel == null) {
            require(caught instanceof ResourceValidationCancelledException, "native true becomes checked resource cancellation");
            evidence.put("checkedCancellation", true);
        } else {
            require(caught == sentinel, "native supplier sentinel preserves exact exception identity: " + kind);
        }
        evidence.put("suppressedTypes", Arrays.stream(caught.getSuppressed()).map(value -> value.getClass().getName()).toList());
        evidence.put("phase", "PASS");
    }

    /** Diagnostic positioning only: injection is impossible until the real native encode frame exists. */
    private static final class NativeEncodePoll implements BooleanSupplier {
        private final Throwable sentinel;
        private final boolean inject;
        private int polls;
        private int nativePolls;
        private boolean triggered;
        private List<String> firstNativeStack = List.of();

        NativeEncodePoll(Throwable sentinel, boolean inject) { this.sentinel = sentinel; this.inject = inject; }

        @Override public boolean getAsBoolean() {
            polls++;
            List<StackWalker.StackFrame> frames = StackWalker.getInstance().walk(stack -> stack.toList());
            boolean inside = frames.stream().anyMatch(frame -> frame.getClassName().equals(NativeItemCatalog.class.getName())
                    && frame.getMethodName().equals("encode"));
            if (!inside) return false;
            nativePolls++;
            if (firstNativeStack.isEmpty()) firstNativeStack = frames.stream().map(Object::toString).toList();
            if (!inject) return false;
            triggered = true;
            if (sentinel instanceof RuntimeException failure) throw failure;
            if (sentinel instanceof Error failure) throw failure;
            return true;
        }
    }

    private static ObjectGraph dirtyGraph(ExtensionRegistry registry, ObjectGraph graph) {
        ObjectCatalog objects = ObjectCatalog.activate(registry);
        List<ObjectNode> nodes = new ArrayList<>();
        for (ObjectNode node : graph.nodes()) {
            if (node.id().equals(graph.rootId())) {
                BoMapRoot root = (BoMapRoot) node.value().content();
                nodes.add(objects.capture(node.id(), node.parent(), node.role(), BoMapValues.ROOT, BoMapRoot.class,
                        new BoMapRoot(root.holder(), "q53_unsaved_do_not_encode", root.dimension(), root.sourceGameDataVersion(), root.settings())));
            } else nodes.add(node);
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static List<Map<String, String>> diagnostics(ProjectSession session) {
        return session.problems().stream().map(problem -> Map.of("severity", problem.severity().toString(),
                "code", problem.code().toString(), "target", problem.target())).toList();
    }

    private static Map<String, String> hashes(Path root) throws Exception {
        Map<String, String> result = new TreeMap<>();
        try (var paths = Files.walk(root)) {
            for (Path path : paths.toList()) {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                require(!attributes.isSymbolicLink() && !attributes.isOther(), "saved input contains link/reparse point");
                if (attributes.isRegularFile()) result.put(root.relativize(path).toString(), sha(Files.readAllBytes(path)));
                else require(attributes.isDirectory(), "saved input component must be regular file/directory");
            }
        }
        return result;
    }
    private static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static void writeJson(Path output, String name, Object value) throws IOException {
        ProbePaths.write(output, name, (new GsonBuilder().setPrettyPrinting().create().toJson(value) + "\n")
                .getBytes(StandardCharsets.UTF_8));
    }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
