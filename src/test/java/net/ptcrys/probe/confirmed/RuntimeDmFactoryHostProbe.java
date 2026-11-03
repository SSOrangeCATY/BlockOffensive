package net.ptcrys.probe.confirmed;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.host.v1201.runtime.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoding;
import net.ptcrys.blockoffensive.editor.settings.*;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.blockoffensive.map.shop.ItemType;
import net.ptcrys.fpsmatch.FPSMatch;
import net.ptcrys.fpsmatch.common.capability.map.GameEndTeleportCapability;
import net.ptcrys.fpsmatch.common.capability.team.*;
import net.ptcrys.fpsmatch.common.shop.functional.ReturnGoodsModule;
import net.ptcrys.fpsmatch.core.*;
import net.ptcrys.fpsmatch.core.capability.*;
import net.ptcrys.fpsmatch.core.data.*;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.persistence.RuntimeItemStackCodec;
import net.ptcrys.fpsmatch.core.shop.functional.ListenerModule;
import net.ptcrys.fpsmatch.core.shop.runtime.*;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.domain.item.*;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.*;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactories;
import net.ptcrys.fpsmatch.editor.common.backend.windows.WindowsFileIdentityProvider;
import net.ptcrys.fpsmatch.editor.core.installation.InstallationBundle;
import net.ptcrys.fpsmatch.editor.core.installation.InstallationPlan;
import net.ptcrys.fpsmatch.editor.core.installation.LocalInstallationIndex;
import net.ptcrys.fpsmatch.editor.common.model.geometry.*;
import net.ptcrys.fpsmatch.editor.core.session.*;
import net.ptcrys.fpsmatch.editor.core.storage.*;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import net.ptcrys.fpsmatch.editor.core.worldaccess.*;

/** Complete BO content observed through the real saved-project/host seam in isolated worlds. */
final class RuntimeDmFactoryHostProbe {
    private static final UUID DOCUMENT = UUID.fromString("51373900-0000-0000-0000-000000000079");
    private static final UUID CHANGE = UUID.fromString("51373900-0000-0000-0000-000000000101");
    private static final UUID UNUSED = UUID.fromString("51373900-0000-0000-0000-000000000102");
    private static final UUID RETURN_A = UUID.fromString("51373900-0000-0000-0000-000000000103");
    private static final UUID RETURN_B = UUID.fromString("51373900-0000-0000-0000-000000000104");
    private static final EditorId MAIN = id("project:main"), SECONDARY = id("project:secondary");
    private RuntimeDmFactoryHostProbe() { }

    private static List<ReleasedGraph> publicationFailureGraphs;
    private static BusyRetirement busyRetirement;

    /** Actual shop publication keeps the complete old graph open until the real core stop. */
    static JsonObject runRetirementBusy(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path directory) throws IOException {
        guard(core, template, binding, freshCheck, directory);
        require(busyRetirement == null, "An old DM is already retained");
        Files.createDirectory(directory);
        ExtensionRegistry registry = ((FPSMatch) ModList.get().getModContainerById("fpsmatch").orElseThrow().getMod()).editorRegistry();
        Baseline baseline = new Baseline(core, template);
        InstallationPlan.Key key = new InstallationPlan.Key(CSDeathMatchMap.TYPE, freshName());
        var controller = core.runtimeInstallations();
        Path indexDirectory = core.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve(".editor-platform/installations");
        try (Fixture a = fixture(directory.resolve("source-a"), registry, graph(registry, "unreferenced-return"));
             Fixture b = fixture(directory.resolve("source-b"), registry, graph(registry, "complex"));
             InstallationBundle<BoDmRuntimeEncoding> bundleA = InstallationBundle.capture(a.access, a.prepared, registry,
                     directory.resolve("a.zip"), directory.resolve("check-a"), new WindowsFileIdentityProvider(), () -> false);
             InstallationBundle<BoDmRuntimeEncoding> bundleB = InstallationBundle.capture(b.access, b.prepared, registry,
                     directory.resolve("b.zip"), directory.resolve("check-b"), new WindowsFileIdentityProvider(), () -> false)) {
            InstallationPlan planA = bundleA.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions());
            InstallationPlan planB = bundleB.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions());
            NativeMapFactories.Candidate old = controller.install(core, registry, bundleA, planA,
                    binding, freshCheck.get(), UUID.randomUUID(), () -> false);
            var beforeRecords = Map.copyOf(controller.records());
            var expected = beforeRecords.get(key);
            ReleasedGraph oldGraph = new ReleasedGraph(core, old, a.prepared.value(), binding, "unreferenced-return");
            SavedProject before = controller.lookupRequest(controller.lookupRequest(UUID.randomUUID()).currentCommitId()).saved();
            UUID preparedRequest = UUID.randomUUID();
            WorldBindingCheckResult check = freshCheck.get();
            BusyRetirement observation = new BusyRetirement(oldGraph);
            try {
                var readinessField = RuntimeMapLease.class.getDeclaredField("beforeClose"); readinessField.setAccessible(true);
                var releaseField = RuntimeMapLease.class.getDeclaredField("release"); releaseField.setAccessible(true);
                Runnable readiness = (Runnable) readinessField.get(oldGraph.lease);
                Runnable release = (Runnable) releaseField.get(oldGraph.lease);
                readinessField.set(oldGraph.lease, (Runnable) () -> {
                    observation.readinessCalls++;
                    if (observation.readinessCalls == 1) {
                        require(observation.preparedBeforeWithdrawal, "PREPARED was not witnessed before old withdrawal");
                        oldGraph.assertOpen(); oldGraph.assertInvisible();
                        try {
                            var prepared = controller.lookupRequest(preparedRequest);
                            require(prepared.status() == LocalProjectStore.RequestStatus.PUBLISHED
                                    && prepared.currentCommitId().equals(preparedRequest), "PREPARED was not durable before readiness");
                            byte[] head = Files.readAllBytes(indexDirectory.resolve("CURRENT"));
                            require(JsonParser.parseString(new String(head, StandardCharsets.UTF_8)).getAsJsonObject()
                                    .get("commitId").getAsString().equals(preparedRequest.toString()), "PREPARED CURRENT differs");
                            assertRecordStage(indexDirectory, prepared.saved(), planB, "PREPARED");
                            require(Arrays.equals(head, Files.readAllBytes(directory.resolve("prepared-CURRENT.json"))), "Prepared witness changed before readiness");
                        } catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
                    } else {
                        require(observation.readinessCalls == 2 && !core.isActive(), "Old lease retried before actual core stop");
                        oldGraph.assertOpen(); oldGraph.assertInvisible(); observation.openAtCoreStop = true;
                    }
                    try { readiness.run(); }
                    catch (RuntimeException | Error failure) {
                        require(observation.readinessCalls == 1, "Core stop readiness failed");
                        observation.failure = failure; throw failure;
                    }
                });
                releaseField.set(oldGraph.lease, (Runnable) () -> {
                    require(!core.isActive() && observation.releases++ == 0, "Shared release did not first occur at actual core stop");
                    oldGraph.assertConsumersReleased(); observation.consumersBeforeRelease = true;
                    release.run(); oldGraph.assertReleased();
                });
            } catch (ReflectiveOperationException failure) { throw new IOException("Diagnostic lease observer access failed", failure); }
            var kits = oldGraph.map.getCT().getCapabilityMap().get(StartKitsCapability.class).orElseThrow().runtimeKits().orElseThrow();
            int[] constructorCheckpoints = {0};
            RuntimeDmFactoryFaultProbe.PublishingRetirement publication;
            try {
                Object store = field(field(controller, "index"), "store");
                var checkpointField = LocalProjectStore.class.getDeclaredField("checkpoint"); checkpointField.setAccessible(true);
                Object original = checkpointField.get(store);
                Object checkpoint = java.lang.reflect.Proxy.newProxyInstance(original.getClass().getClassLoader(),
                        new Class<?>[] {checkpointField.getType()}, (proxy, method, args) -> {
                            require(method.getName().equals("reached") && args.length == 1, "Unexpected store checkpoint");
                            if (args[0].toString().equals("AFTER_PUBLISH") && !observation.preparedBeforeWithdrawal) {
                                core.requireInstalledRuntimeMap(oldGraph.map, oldGraph.lease, key); oldGraph.assertOpen();
                                var prepared = controller.lookupRequest(preparedRequest);
                                require(prepared.status() == LocalProjectStore.RequestStatus.PUBLISHED
                                        && prepared.currentCommitId().equals(preparedRequest), "Prepared receipt absent before withdrawal");
                                assertRecordStage(indexDirectory, prepared.saved(), planB, "PREPARED");
                                writeForced(directory.resolve("prepared-CURRENT.json"), Files.readAllBytes(indexDirectory.resolve("CURRENT")));
                                observation.preparedBeforeWithdrawal = true;
                            }
                            return null;
                        });
                checkpointField.set(store, checkpoint);
                try {
                    publication = RuntimeDmFactoryFaultProbe.publishingRetirement(oldGraph.map, kits,
                    () -> controller.replace(core, registry, bundleB, planB, expected, old, binding, check, preparedRequest, () -> {
                        if (Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(frame ->
                                frame.getClassName().equals(BoDmRuntimeFactory.class.getName()) && frame.getMethodName().equals("construct")))
                            constructorCheckpoints[0]++;
                        return false;
                    }), oldGraph::assertOpen);
                } finally { checkpointField.set(store, original); }
            } catch (ReflectiveOperationException failure) { throw new IOException("Diagnostic durable witness access failed", failure); }
            require(publication.failure() == observation.failure && observation.failure != null
                    && observation.failure.getSuppressed().length == 0 && observation.readinessCalls == 1
                    && observation.releases == 0 && constructorCheckpoints[0] == 0, "Real retirement BUSY identity/order differs");
            oldGraph.assertOpen(); oldGraph.assertInvisible(); oldGraph.shops.forEach(RuntimeShop::getStartMoney);
            require(controller.status().name().equals("RECOVERY_REQUIRED"), "BUSY replacement did not protect controller");
            var durable = controller.lookupRequest(controller.lookupRequest(UUID.randomUUID()).currentCommitId());
            require(durable.status() == LocalProjectStore.RequestStatus.PUBLISHED
                    && durable.saved().parentCommitId().equals(preparedRequest), "R2 publication parent differs");
            assertRecordStage(indexDirectory, durable.saved(), planB, "RECOVERY_REQUIRED");
            var expectedRecords = new HashMap<>(beforeRecords);
            expectedRecords.put(key, new LocalInstallationIndex.Record(planB, LocalInstallationIndex.State.RECOVERY_REQUIRED,
                    bundleB.bytes(), new LocalInstallationIndex.Previous(planA, bundleA.bytes())));
            try {
                require(((LocalInstallationIndex) field(controller, "index")).records().equals(expectedRecords), "Actual R2 complete records differ");
            } catch (ReflectiveOperationException failure) { throw new IOException(failure); }
            var state = durable.saved().state();
            require(state.assets().get(planA.installationId()).content().equals(bundleA.bytes())
                    && state.assets().get(planB.installationId()).content().equals(bundleB.bytes())
                    && state.documents().get(planB.installationId()).assetDependencies().equals(Set.of(planA.installationId(), planB.installationId())),
                    "R2 lost the exact dual archive retention root");
            for (var pair : List.of(Map.entry(bundleA, "a.zip"), Map.entry(bundleB, "b.zip")))
                require(Arrays.equals(Files.readAllBytes(directory.resolve(pair.getValue())), Files.readAllBytes(
                        indexDirectory.resolve("assets/" + pair.getKey().bytes().sha256() + ".blob"))), "R2 changed archive bytes");
            var beforeDocuments = new TreeMap<>(before.state().documents()); beforeDocuments.remove(planA.installationId());
            var afterDocuments = new TreeMap<>(state.documents()); afterDocuments.remove(planB.installationId());
            var beforeAssets = new TreeMap<>(before.state().assets()); beforeAssets.remove(planA.installationId());
            var afterAssets = new TreeMap<>(state.assets()); afterAssets.remove(planA.installationId()); afterAssets.remove(planB.installationId());
            require(beforeDocuments.equals(afterDocuments) && beforeAssets.equals(afterAssets), "R2 changed unrelated complete records/assets");
            byte[] recoveryHead = Files.readAllBytes(indexDirectory.resolve("CURRENT"));
            writeForced(directory.resolve("recovery-CURRENT.json"), recoveryHead);
            require(controller.lookupRequest(preparedRequest).status() == LocalProjectStore.RequestStatus.PUBLISHED,
                    "Prepared publication receipt was lost");
            expectLease("recovery_required", () -> core.requireUnoccupiedMapName(key.type(), key.name()));
            expectLease("recovery_required", () -> controller.reopenBundle(key, registry, BoDmRuntimeEncoding.class,
                    directory.resolve("forbidden.zip"), directory.resolve("forbidden"), () -> false));
            require(controller.status().name().equals("RECOVERY_REQUIRED") && !Files.exists(directory.resolve("forbidden.zip")), "R2 protection changed");
            a.unchanged(); b.unchanged(); baseline.verify(core, template, oldGraph.scoreboardTeams());
            busyRetirement = observation;
            JsonObject report = new JsonObject(); report.addProperty("status", "PASS"); report.addProperty("kind", "complete-dm-retirement-busy");
            report.addProperty("type", key.type()); report.addProperty("name", key.name());
            report.addProperty("preparedRequestId", preparedRequest.toString()); report.addProperty("recoveryRequestId", durable.currentCommitId().toString());
            report.addProperty("physicalChecksUsed", 2); report.addProperty("coreStopRetryPending", true);
            report.addProperty("readinessCalls", observation.readinessCalls); report.addProperty("releaseCount", observation.releases);
            report.addProperty("newFactoryCheckpoints", constructorCheckpoints[0]); report.addProperty("suppressedCount", observation.failure.getSuppressed().length);
            report.add("directShopPublication", publication.evidence());
            for (String fact : List.of("actualPreparedDurableBeforeWithdrawalReadiness", "exactRealShopBusyThrowablePreserved",
                    "oldCompleteGraphOpenAndInvisible", "newConstructorNotEntered", "actualRecoveryRequiredPublished",
                    "bothExactArchiveBytesAndRetentionRoots", "unrelatedCompleteRecordsAndAssetsUnchanged",
                    "exactPublishedReceiptDoesNotReleaseProtection", "sourceAndOriginalGraphUnchanged")) report.addProperty(fact, true);
            return report;
        }
    }

    private static void assertRecordStage(Path directory, SavedProject saved, InstallationPlan plan, String stage) throws IOException {
        var document = saved.state().documents().get(plan.installationId());
        try (var input = new java.io.DataInputStream(Files.newInputStream(directory.resolve("documents/" + document.content().sha256() + ".blob")))) {
            require(input.readInt() == 0x45444931 && input.readInt() == 2 && input.readUTF().equals(stage), "Wrong actual published R2 stage");
        }
    }

    private static final class BusyRetirement {
        final ReleasedGraph graph;
        int readinessCalls, releases;
        Throwable failure;
        boolean consumersBeforeRelease, preparedBeforeWithdrawal, openAtCoreStop;
        BusyRetirement(ReleasedGraph graph) { this.graph = graph; }
    }

    static List<PlayerTeam> failedRetirementScoreboardTeams() {
        return busyRetirement == null ? List.of() : busyRetirement.graph.scoreboardTeams();
    }

    static JsonObject assertRetirementBusyStopped() {
        var observation = busyRetirement;
        require(observation != null && !observation.graph.core.isActive() && observation.readinessCalls == 2
                && observation.releases == 1 && observation.consumersBeforeRelease && observation.openAtCoreStop,
                "Actual core stop did not retire retained DM exactly once");
        observation.graph.assertReleased();
        observation.graph.candidate.close(); observation.graph.assertReleased();
        require(observation.readinessCalls == 2 && observation.releases == 1, "Diagnostic close retried actual retirement");
        busyRetirement = null;
        JsonObject report = new JsonObject(); report.addProperty("status", "PASS"); report.addProperty("case", "dm-retirement-busy-core-stop-retry");
        report.addProperty("readinessCalls", observation.readinessCalls); report.addProperty("releaseCount", observation.releases);
        report.addProperty("consumerClosureObservedBeforeRelease", true); report.addProperty("scoreboardRemovalObservedBeforeRelease", true);
        report.addProperty("retiredByActualCoreStopBeforeDiagnosticClose", true);
        report.addProperty("oldCompleteGraphOpenAtActualCoreStop", true);
        return report;
    }

    /** Diagnostic fault on the real controller's store; neither its index nor authority is replaced. */
    static JsonObject runPublicationUnknown(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path directory, String fault) throws IOException {
        require(Set.of("Q81_PUBLICATION_UNKNOWN_V1\n", "Q81_PUBLICATION_HALT_ACTIVE_V1\n",
                "Q81_PUBLICATION_HALT_PREPARED_V1\n").contains(fault), "Invalid publication fault mode");
        guard(core, template, binding, freshCheck, directory);
        Files.createDirectory(directory);
        ExtensionRegistry registry = ((FPSMatch) ModList.get().getModContainerById("fpsmatch").orElseThrow().getMod()).editorRegistry();
        Baseline baseline = new Baseline(core, template);
        InstallationPlan.Key key = new InstallationPlan.Key(CSDeathMatchMap.TYPE, freshName());
        var controller = core.runtimeInstallations();
        Path indexDirectory = core.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve(".editor-platform/installations");
        IOException injected = new IOException("Q81 exact ACTIVE AFTER_PUBLISH failure");
        try (Fixture a = fixture(directory.resolve("source-a"), registry, graph(registry, "unreferenced-return"));
             Fixture b = fixture(directory.resolve("source-b"), registry, graph(registry, "complex"));
             InstallationBundle<BoDmRuntimeEncoding> bundleA = InstallationBundle.capture(a.access, a.prepared, registry,
                     directory.resolve("a.zip"), directory.resolve("check-a"), new WindowsFileIdentityProvider(), () -> false);
             InstallationBundle<BoDmRuntimeEncoding> bundleB = InstallationBundle.capture(b.access, b.prepared, registry,
                     directory.resolve("b.zip"), directory.resolve("check-b"), new WindowsFileIdentityProvider(), () -> false)) {
            InstallationPlan planA = bundleA.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions());
            InstallationPlan planB = bundleB.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions());
            NativeMapFactories.Candidate old = controller.install(core, registry, bundleA, planA,
                    binding, freshCheck.get(), UUID.randomUUID(), () -> false);
            var expected = controller.records().get(key);
            ReleasedGraph oldGraph = new ReleasedGraph(core, old, a.prepared.value(), binding, "unreferenced-return");
            SavedProject before = controller.lookupRequest(controller.lookupRequest(UUID.randomUUID()).currentCommitId()).saved();
            int[] publications = {0};
            UUID[] activeRequest = {null};
            ReleasedGraph[] newGraph = {null};
            UUID preparedRequest = UUID.randomUUID();
            WorldBindingCheckResult check = freshCheck.get();
            Throwable failure;
            try {
                Object index = field(controller, "index");
                Object store = field(index, "store");
                var checkpointField = LocalProjectStore.class.getDeclaredField("checkpoint");
                checkpointField.setAccessible(true);
                Object original = checkpointField.get(store);
                Object checkpoint = java.lang.reflect.Proxy.newProxyInstance(original.getClass().getClassLoader(),
                        new Class<?>[] {checkpointField.getType()}, (proxy, method, args) -> {
                            require(method.getName().equals("reached") && args.length == 1, "Unexpected checkpoint invocation");
                            if (!args[0].toString().equals("AFTER_PUBLISH")) return null;
                            int phase = ++publications[0];
                            require(phase <= 2, "Unexpected third publication after injected UNKNOWN");
                            byte[] head = Files.readAllBytes(indexDirectory.resolve("CURRENT"));
                            JsonObject current = JsonParser.parseString(new String(head, StandardCharsets.UTF_8)).getAsJsonObject();
                            UUID commit = UUID.fromString(current.get("commitId").getAsString());
                            var durable = controller.lookupRequest(commit);
                            require(durable.status() == LocalProjectStore.RequestStatus.PUBLISHED
                                    && durable.currentCommitId().equals(commit), "Actual publication receipt absent at checkpoint");
                            Files.write(directory.resolve(phase == 1 ? "prepared-CURRENT.json" : "active-CURRENT.json"), head,
                                    StandardOpenOption.CREATE_NEW);
                            var document = durable.saved().state().documents().get(planB.installationId());
                            try (var input = new java.io.DataInputStream(Files.newInputStream(indexDirectory.resolve(
                                    "documents/" + document.content().sha256() + ".blob")))) {
                                require(input.readInt() == 0x45444931 && input.readInt() == 2
                                        && input.readUTF().equals(phase == 1 ? "PREPARED" : "ACTIVE"), "Wrong actual published stage");
                            }
                            if (phase == 1) {
                                require(commit.equals(preparedRequest), "First published request is not the replacement CAS");
                                core.requireInstalledRuntimeMap(oldGraph.map, oldGraph.lease, key);
                                if (fault.equals("Q81_PUBLICATION_HALT_PREPARED_V1\n"))
                                    haltAtPublication(directory, head, durable.saved(), planA, bundleA.bytes(), planB, bundleB.bytes(), false);
                                return null;
                            }
                            activeRequest[0] = commit;
                            NativeMapFactories.Candidate candidate = (NativeMapFactories.Candidate) field(field(controller, "attempt"), "candidate");
                            newGraph[0] = new ReleasedGraph(core, candidate, b.prepared.value(), binding, "complex");
                            core.requireInstalledRuntimeMap(newGraph[0].map, newGraph[0].lease, key);
                            oldGraph.assertReleased();
                            require(newGraph[0].map != oldGraph.map && newGraph[0].map.mapName.equals(oldGraph.map.mapName),
                                    "UNKNOWN boundary is not an actual same-name replacement");
                            if (fault.equals("Q81_PUBLICATION_HALT_ACTIVE_V1\n"))
                                haltAtPublication(directory, head, durable.saved(), planA, bundleA.bytes(), planB, bundleB.bytes(), true);
                            throw injected;
                        });
                checkpointField.set(store, checkpoint);
                try {
                    failure = caughtChecked(() -> controller.replace(core, registry, bundleB, planB, expected, old,
                            binding, check, preparedRequest, () -> false));
                } finally { checkpointField.set(store, original); }
            } catch (ReflectiveOperationException reflection) { throw new IOException("Diagnostic checkpoint access failed", reflection); }
            require(failure instanceof ProjectStorageException storage && storage.code() == ProjectStorageException.Code.RESULT_UNKNOWN
                    && storage.getCause() == injected && publications[0] == 2 && activeRequest[0] != null && newGraph[0] != null,
                    "Actual ACTIVE publication did not preserve exact RESULT_UNKNOWN cause");
            oldGraph.assertReleased(); newGraph[0].assertReleased();
            require(controller.status().name().equals("RECOVERY_REQUIRED"), "UNKNOWN did not protect controller");
            var durable = controller.lookupRequest(activeRequest[0]);
            require(durable.status() == LocalProjectStore.RequestStatus.PUBLISHED
                    && durable.currentCommitId().equals(activeRequest[0]), "Exact UNKNOWN request is not durably published");
            var state = durable.saved().state();
            require(state.assets().get(planA.installationId()).content().equals(bundleA.bytes())
                    && state.assets().get(planB.installationId()).content().equals(bundleB.bytes()), "UNKNOWN lost a retained archive");
            for (var pair : List.of(Map.entry(bundleA, "a.zip"), Map.entry(bundleB, "b.zip")))
                require(Arrays.equals(Files.readAllBytes(directory.resolve(pair.getValue())), Files.readAllBytes(
                        indexDirectory.resolve("assets/" + pair.getKey().bytes().sha256() + ".blob"))), "UNKNOWN changed archive bytes");
            require(state.documents().get(planB.installationId()).assetDependencies().equals(Set.of(planA.installationId(), planB.installationId())),
                    "UNKNOWN lost the dual-input retention root");
            var beforeDocuments = new TreeMap<>(before.state().documents()); beforeDocuments.remove(planA.installationId());
            var afterDocuments = new TreeMap<>(state.documents()); afterDocuments.remove(planB.installationId());
            var beforeAssets = new TreeMap<>(before.state().assets()); beforeAssets.remove(planA.installationId());
            var afterAssets = new TreeMap<>(state.assets()); afterAssets.remove(planA.installationId()); afterAssets.remove(planB.installationId());
            require(beforeDocuments.equals(afterDocuments) && beforeAssets.equals(afterAssets), "UNKNOWN changed unrelated complete records/assets");
            require(controller.lookupRequest(preparedRequest).status() == LocalProjectStore.RequestStatus.PUBLISHED
                    && controller.lookupRequest(UUID.randomUUID()).status() == LocalProjectStore.RequestStatus.UNKNOWN,
                    "UNKNOWN receipt queries differ");
            expectLease("recovery_required", () -> core.requireUnoccupiedMapName(key.type(), key.name()));
            expectLease("recovery_required", () -> controller.reopenBundle(key, registry, BoDmRuntimeEncoding.class,
                    directory.resolve("forbidden.zip"), directory.resolve("forbidden"), () -> false));
            require(controller.status().name().equals("RECOVERY_REQUIRED") && !Files.exists(directory.resolve("forbidden.zip")),
                    "Receipt query or reopen released protection");
            a.unchanged(); b.unchanged(); baseline.verify(core, template);
            publicationFailureGraphs = List.of(oldGraph, newGraph[0]);
            JsonObject report = new JsonObject();
            report.addProperty("status", "PASS"); report.addProperty("kind", "complete-dm-publication-unknown");
            report.addProperty("type", key.type()); report.addProperty("name", key.name());
            report.addProperty("preparedRequestId", preparedRequest.toString()); report.addProperty("activeRequestId", activeRequest[0].toString());
            report.addProperty("physicalChecksUsed", 2); report.addProperty("coreStopRetryPending", false);
            report.addProperty("suppressedCount", failure.getSuppressed().length);
            for (String fact : List.of("exactStoreCheckpointRestored", "actualPreparedThenActivePublished", "exactUnknownCausePreserved",
                    "newCompleteComplexGraphPublishedBeforeFault", "oldAndNewGraphsRetired", "bothExactArchiveBytesAndRetentionRoots",
                    "unrelatedCompleteRecordsAndAssetsUnchanged", "exactPublishedReceiptDoesNotReleaseProtection", "sourceAndOriginalGraphUnchanged"))
                report.addProperty(fact, true);
            return report;
        }
    }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        var field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object);
    }

    /** Only this opt-in diagnostic kills its own isolated JVM, after the exact durable boundary witness is forced. */
    private static void haltAtPublication(Path directory, byte[] head, SavedProject saved, InstallationPlan oldPlan,
            BlobRef oldBundle, InstallationPlan newPlan, BlobRef newBundle, boolean active) throws IOException {
        int exitCode = active ? 81 : 82;
        JsonObject boundary = new JsonObject();
        boundary.addProperty("schema", "Q81_RUNTIME_INSTALLATION_INTERRUPTION_V1");
        boundary.addProperty("stage", active ? "ACTIVE" : "PREPARED");
        boundary.addProperty("processId", ProcessHandle.current().pid());
        boundary.addProperty("processStartedAt", ProcessHandle.current().info().startInstant().orElseThrow().toString());
        boundary.addProperty("expectedExitCode", exitCode);
        boundary.addProperty("inputManifestSha256", sha256(Files.readAllBytes(directory.getParent().resolve("input-manifest.json"))));
        boundary.addProperty("markerSha256", sha256(Files.readAllBytes(directory.getParent().resolve("q81-publication-unknown.txt"))));
        boundary.addProperty("currentSha256", sha256(head));
        boundary.addProperty("currentCommitId", saved.commitId().toString());
        boundary.addProperty("parentCommitId", saved.parentCommitId().toString());
        boundary.addProperty("type", newPlan.key().type()); boundary.addProperty("name", newPlan.key().name());
        boundary.addProperty("installationId", newPlan.installationId().toString());
        boundary.addProperty("previousInstallationId", oldPlan.installationId().toString());
        boundary.addProperty("bundleSha256", newBundle.sha256()); boundary.addProperty("previousBundleSha256", oldBundle.sha256());
        boundary.addProperty("fullGraphVerified", active); boundary.addProperty("oldInstalledAtBoundary", !active);
        writeForced(directory.resolve("interruption-CURRENT.json"), head);
        writeForced(directory.resolve("interruption.json"), new Gson().toJson(boundary).getBytes(StandardCharsets.UTF_8));
        Runtime.getRuntime().halt(exitCode);
        throw new AssertionError("Diagnostic halt returned");
    }

    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
    }

    private static void writeForced(Path path, byte[] bytes) throws IOException {
        try (var channel = java.nio.channels.FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var buffer = java.nio.ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
    }

    static JsonObject assertPublicationUnknownStopped() {
        require(publicationFailureGraphs != null && publicationFailureGraphs.size() == 2, "Missing UNKNOWN retirement observations");
        for (var graph : publicationFailureGraphs) { graph.assertReleased(); graph.candidate.close(); graph.assertReleased(); }
        publicationFailureGraphs = null;
        JsonObject report = new JsonObject(); report.addProperty("status", "PASS");
        report.addProperty("case", "publication-unknown-core-stop-already-terminal");
        report.addProperty("bothGraphsStillReleased", true); report.addProperty("diagnosticCloseOnlyAfterRetirementObserved", true);
        return report;
    }

    private static final class ReleasedGraph {
        final FPSMCore core;
        final NativeMapFactories.Candidate candidate;
        final CSDeathMatchMap map;
        final RuntimeMapLease lease;
        final List<ServerTeam> teams;
        final List<CapabilityMap<?, ?>> containers = new ArrayList<>();
        final List<RuntimeItemTemplates.Template> handles = new ArrayList<>();
        final List<RuntimeShop<?>> shops = new ArrayList<>();
        final Map<CapabilityMap<?, ?>, List<? extends FPSMCapability<?>>> openContents = new IdentityHashMap<>();
        ReleasedGraph(FPSMCore core, NativeMapFactories.Candidate candidate, BoDmRuntimeEncoding encoding, WorldBinding binding, String variant) {
            this.core = core; this.candidate = candidate; this.map = (CSDeathMatchMap) candidate.map(); this.lease = candidate.lease();
            verify(map, encoding, binding, handles, shops, variant);
            teams = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
            containers.add(map.getCapabilityMap()); teams.forEach(team -> containers.add(team.getCapabilityMap()));
            containers.forEach(container -> openContents.put(container, List.copyOf(container.values())));
            require(containers.size() == 4 && teams.size() == 3 && !handles.isEmpty() && shops.size() == 2, "Incomplete observed DM graph");
        }
        List<PlayerTeam> scoreboardTeams() { return teams.stream().map(ServerTeam::getPlayerTeam).toList(); }
        void assertInvisible() {
            require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(value -> value == map), "Failed DM is still visible");
        }
        void assertOpen() {
            require(candidate.map() == map && candidate.lease() == lease, "Retained candidate identity changed"); lease.requireOpen();
            openContents.forEach((container, expected) -> {
                require(!container.isClosed() && container.values().size() == expected.size(), "Retained consumer closed or changed");
                for (var value : expected) require(container.values().stream().anyMatch(item -> item == value), "Retained consumer identity changed");
            });
            for (var team : teams) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "Retained scoreboard identity changed");
            handles.forEach(RuntimeItemTemplates.Template::requireAvailable);
            for (var shop : shops) try { require(Boolean.FALSE.equals(field(shop, "closed")), "Retained shop closed"); }
                catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
        }
        void assertConsumersReleased() {
            for (var container : containers) require(container.isClosed() && container.values().isEmpty(), "Failed DM consumer retained");
            for (var team : teams) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) != team.getPlayerTeam(),
                    "Failed DM scoreboard identity retained");
        }
        void assertReleased() {
            expectLease("closed", candidate::map); expectLease("closed", lease::requireOpen);
            assertInvisible(); assertConsumersReleased();
            for (var handle : handles) require(caught(handle::get) instanceof RuntimeItemException, "Failed DM template retained");
            for (var shop : shops) require(caught(shop::getStartMoney) instanceof RuntimeItemException, "Failed DM shop retained");
        }
    }

    static JsonObject runRecovery(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path directory,
            JsonObject restart) throws IOException {
        guard(core, template, binding, freshCheck, directory);
        Files.createDirectory(directory);
        ExtensionRegistry registry = ((FPSMatch) ModList.get().getModContainerById("fpsmatch").orElseThrow().getMod()).editorRegistry();
        InstallationPlan.Key key = new InstallationPlan.Key(restart.get("type").getAsString(), restart.get("name").getAsString());
        var before = Map.copyOf(core.runtimeInstallations().records());
        var expected = before.get(key);
        boolean previous = restart.has("selection") && restart.get("selection").getAsString().equals("previous");
        require(expected != null && expected.state().name().equals(restart.has("sourceState")
                ? restart.get("sourceState").getAsString() : "ACTIVE")
                && expected.plan().factoryId().equals(BoDmRuntimeFactory.ID), "Restart record is not the prior complete DM");
        require(!previous || expected.previous() != null, "Restart selected missing Previous");
        InstallationPlan selectedPlan = previous ? expected.previous().plan() : expected.plan();
        BlobRef selectedBundle = previous ? expected.previous().bundle() : expected.bundle();
        require(selectedBundle.sha256().equals(restart.get("bundleSha256").getAsString())
                && selectedBundle.size() == restart.get("bundleBytes").getAsLong(), "Prior selected archive evidence differs");
        var after = new HashMap<>(before);
        after.put(key, new LocalInstallationIndex.Record(selectedPlan, LocalInstallationIndex.State.ACTIVE, selectedBundle,
                previous ? new LocalInstallationIndex.Previous(expected.plan(), expected.bundle()) : expected.previous()));
        Baseline baseline = new Baseline(core, template);
        List<RuntimeItemTemplates.Template> handles = new ArrayList<>();
        List<RuntimeShop<?>> shops = new ArrayList<>();
        List<CapabilityMap<?, ?>> containers = new ArrayList<>();
        List<ServerTeam> roster;
        int[] nested = {0};
        try (InstallationBundle<BoDmRuntimeEncoding> bundle = reopenRecovery(core, previous, key, registry,
                BoDmRuntimeEncoding.class, directory.resolve("retained.zip"), directory.resolve("reopened"), () -> {
                    if (nested[0]++ == 0) {
                        expectLease("busy", () -> core.runtimeInstallations().install(core, registry, null, null, null, null, null, null));
                    }
                    return false;
                })) {
            require(bundle.bytes().equals(selectedBundle), "Restart selected archive differs");
            bundle.requirePlan(selectedPlan);
            String variant = recoveryVariant(bundle.preparation().value());
            require(before.equals(core.runtimeInstallations().records()), "Reopen changed ownership");
            expectLease("persistent_ownership", () -> core.requireUnoccupiedMapName(key.type(), key.name()));
            WorldBindingCheckResult check = freshCheck.get();
            var wrongRecord = new LocalInstallationIndex.Record(expected.plan(), expected.state() == LocalInstallationIndex.State.ACTIVE
                    ? LocalInstallationIndex.State.PREPARED : LocalInstallationIndex.State.ACTIVE, expected.bundle(), expected.previous());
            int[] wrongCallbacks = {0};
            Throwable wrong = caughtChecked(() -> resumeRecovery(core, previous, registry, bundle, wrongRecord,
                    binding, check, UUID.randomUUID(), () -> { wrongCallbacks[0]++; return false; }));
            require(wrong instanceof ProjectStorageException conflict && conflict.code() == ProjectStorageException.Code.CONFLICT
                    && wrongCallbacks[0] == 0 && before.equals(core.runtimeInstallations().records()),
                    "Wrong restart record reached callbacks or changed ownership");
            Throwable cancelled = caughtChecked(() -> resumeRecovery(core, previous, registry, bundle, expected,
                    binding, check, UUID.randomUUID(), () -> true));
            require(cancelled instanceof net.ptcrys.fpsmatch.editor.core.resources.ResourceValidationCancelledException,
                    "Recovery early cancellation differs");
            require(before.equals(core.runtimeInstallations().records()), "Cancelled recovery changed records");
            Throwable beforeCommit = caughtChecked(() -> resumeRecovery(core, previous, registry, bundle, expected,
                    binding, check, UUID.randomUUID(), () -> Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(frame ->
                            frame.getClassName().endsWith("MinecraftRuntimeInstallations$Attempt") && frame.getMethodName().equals("begin"))));
            Throwable cancelledInside = beforeCommit instanceof java.io.UncheckedIOException wrapper ? wrapper.getCause() : beforeCommit;
            require(cancelledInside instanceof net.ptcrys.fpsmatch.editor.core.resources.ResourceValidationCancelledException,
                    "Confirmed recovery pre-CAS cancellation differs");
            require(before.equals(core.runtimeInstallations().records()), "Confirmed pre-CAS cancellation changed records");
            UUID request = UUID.randomUUID();
            NativeMapFactories.Candidate candidate = resumeRecovery(core, previous, registry, bundle, expected,
                    binding, freshCheck.get(), request, () -> false);
            CSDeathMatchMap map = (CSDeathMatchMap) candidate.map();
            RuntimeMapLease lease = candidate.lease();
            roster = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
            containers.add(map.getCapabilityMap());
            roster.forEach(team -> containers.add(team.getCapabilityMap()));
            try {
                verify(map, bundle.preparation().value(), binding, handles, shops, variant);
                require(core.getAllMaps().get(key.type()).stream().filter(value -> value == map).count() == 1,
                        "Recovered DM missing or multiply published");
                require(after.equals(core.runtimeInstallations().records()), "Recovery changed other records or failed exact selected plan/backup exchange");
                require(core.runtimeInstallations().lookupRequest(request).status() == LocalProjectStore.RequestStatus.PUBLISHED,
                        "Recovery PREPARED receipt is absent");
                require(core.runtimeInstallations().lookupRequest(UUID.randomUUID()).status() == LocalProjectStore.RequestStatus.UNKNOWN,
                        "Unknown receipt reported success");
                int[] callbacks = {0};
                expectLease("duplicate", () -> resumeRecovery(core, false, registry, bundle, after.get(key),
                        binding, check, UUID.randomUUID(), () -> { callbacks[0]++; return false; }));
                require(callbacks[0] == 0 && after.equals(core.runtimeInstallations().records()), "Live duplicate invoked callbacks or changed records");
                verify(map, bundle.preparation().value(), binding, new ArrayList<>(), new ArrayList<>(), variant);
                expectLease("owned_definition", map::saveConfig);
            } finally { candidate.close(); }
            candidate.close();
            expectLease("closed", lease::requireOpen);
            require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(value -> value == map), "Recovered DM still visible");
            for (var container : containers) require(container.isClosed() && container.values().isEmpty(), "Recovered consumer retained");
            for (var team : roster) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == null, "Recovered scoreboard retained");
            for (var handle : handles) require(caught(handle::get) instanceof RuntimeItemException, "Recovered template retained");
            for (var shop : shops) require(caught(shop::getStartMoney) instanceof RuntimeItemException, "Recovered shop retained");
        }
        baseline.verify(core, template);
        require(after.equals(core.runtimeInstallations().records()), "Recovery erased selected ownership or retained input");
        JsonObject report = new JsonObject();
        report.addProperty("status", "PASS");
        report.addProperty("type", key.type()); report.addProperty("name", key.name());
        report.addProperty("installationId", selectedPlan.installationId().toString());
        report.addProperty("bundleSha256", selectedBundle.sha256());
        report.addProperty("selection", previous ? "previous" : "current");
        report.addProperty("sourceState", expected.state().name());
        report.addProperty("bothInputsPreserved", expected.previous() != null && after.get(key).previous() != null);
        report.addProperty("exactSelectedPlanAndOtherRecords", true);
        report.addProperty("priorProcessId", restart.get("processId").getAsLong());
        report.addProperty("currentProcessId", ProcessHandle.current().pid());
        for (String fact : List.of("freshBindingRequired", "exactRetainedArchiveRevalidated", "fullComplexGraphVerified",
                "reopenReentryBusy", "cancelPreservesRecords", "confirmedPreCasCancelPreservesRecords", "liveDuplicateBeforeCallbacks", "receiptsDoNotGrantPermission",
                "allRecordsAndIdentityPreserved", "allResourcesReleased", "originalGraphUnchanged")) report.addProperty(fact, true);
        return report;
    }

    private static InstallationBundle<BoDmRuntimeEncoding> reopenRecovery(FPSMCore core, boolean previous,
            InstallationPlan.Key key, ExtensionRegistry registry, Class<BoDmRuntimeEncoding> resultType,
            Path archive, Path project, java.util.function.BooleanSupplier cancelled) throws IOException {
        return previous ? core.runtimeInstallations().reopenPreviousBundle(key, registry, resultType, archive, project, cancelled)
                : core.runtimeInstallations().reopenBundle(key, registry, resultType, archive, project, cancelled);
    }

    private static NativeMapFactories.Candidate resumeRecovery(FPSMCore core, boolean previous, ExtensionRegistry registry,
            InstallationBundle<?> bundle, LocalInstallationIndex.Record record, WorldBinding binding,
            WorldBindingCheckResult check, UUID request, java.util.function.BooleanSupplier cancelled) throws IOException {
        return previous ? core.runtimeInstallations().resumePrevious(core, registry, bundle, record, binding, check, request, cancelled)
                : core.runtimeInstallations().resume(core, registry, bundle, record, binding, check, request, cancelled);
    }

    private static String recoveryVariant(BoDmRuntimeEncoding encoding) {
        JsonObject teams = json(encoding.definitionBytes()).getAsJsonObject("data").getAsJsonObject("teams");
        for (String team : List.of("ct", "t")) {
            JsonObject categories = teams.getAsJsonObject(team).getAsJsonObject("capabilities")
                    .getAsJsonObject("ShopCapability").getAsJsonObject("shopData");
            for (var category : categories.entrySet()) for (var slot : category.getValue().getAsJsonArray())
                if (!slot.getAsJsonObject().getAsJsonArray("listenerModule").isEmpty()) return "complex";
        }
        return "unreferenced-return";
    }

    static JsonObject runInstallation(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path directory) throws IOException {
        guard(core, template, binding, freshCheck, directory);
        ExtensionRegistry registry = ((FPSMatch) ModList.get().getModContainerById("fpsmatch")
                .orElseThrow().getMod()).editorRegistry();
        Files.createDirectory(directory);
        Baseline baseline = new Baseline(core, template);
        InstallationPlan.Key key = new InstallationPlan.Key(CSDeathMatchMap.TYPE, freshName());
        List<RuntimeItemTemplates.Template> handles = new ArrayList<>();
        List<RuntimeShop<?>> shops = new ArrayList<>();
        List<CapabilityMap<?, ?>> containers = new ArrayList<>();
        List<ServerTeam> roster;
        try (Fixture fixture = fixture(directory.resolve("source"), registry, graph(registry, "complex"));
             InstallationBundle<BoDmRuntimeEncoding> bundle = InstallationBundle.capture(fixture.access,
                     fixture.prepared, registry, directory.resolve("fixed.zip"), directory.resolve("archive-check"),
                     new WindowsFileIdentityProvider(), () -> false)) {
            InstallationPlan plan = bundle.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID,
                    "1.20.1", binding.dimensions());
            NativeMapFactories.Candidate candidate = core.runtimeInstallations().install(core, registry, bundle,
                    plan, binding, freshCheck.get(), UUID.randomUUID(), () -> false);
            CSDeathMatchMap map = (CSDeathMatchMap) candidate.map();
            RuntimeMapLease lease = candidate.lease();
            roster = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
            containers.add(map.getCapabilityMap());
            roster.forEach(team -> containers.add(team.getCapabilityMap()));
            try {
                require(core.getAllMaps().get(key.type()).stream().filter(value -> value == map).count() == 1,
                        "Installed DM missing or multiply published");
                var record = core.runtimeInstallations().records().get(key);
                require(record != null && record.plan().equals(plan) && record.bundle().equals(bundle.bytes())
                        && record.state() == LocalInstallationIndex.State.ACTIVE, "Complete ACTIVE installation record differs");
                verify(map, fixture.prepared.value(), binding, handles, shops, "complex");
                expectLease("owned_definition", map::saveConfig);
                expectLease("owned_definition", () -> core.getFPSMDataManager().saveData(map, key.name(), true));
                expectLease("persistent_ownership", () -> core.runtimeInstallations().requireLegacyConstruction(key.type(), key.name()));
                require(core.getLegacyMapsByClass(CSDeathMatchMap.class).stream().noneMatch(value -> value == map),
                        "Installed DM entered legacy batch");
                // Exercise the actual BO batch with only this published map visible. A missing filter
                // would hit its owned-definition gate; no manager or legacy IO may be consumed.
                List<BaseMap> exposed = core.getAllMaps().get(key.type());
                List<BaseMap> original = List.copyOf(exposed);
                try { exposed.clear(); exposed.add(map); CSDeathMatchMap.save(null); }
                finally { exposed.clear(); exposed.addAll(original); }
                fixture.unchanged();
            } finally { candidate.close(); }
            candidate.close();
            require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(value -> value == map),
                    "Retired installation remains in GAMES");
            expectLease("closed", lease::requireOpen);
            for (var container : containers) require(container.isClosed() && container.values().isEmpty(), "Installed consumer retained");
            for (var team : roster) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == null,
                    "Installed scoreboard team retained");
            for (var handle : handles) require(caught(handle::get) instanceof RuntimeItemException, "Installed template retained");
            for (var shop : shops) require(caught(shop::getStartMoney) instanceof RuntimeItemException, "Installed shop retained");
            expectLease("persistent_ownership", () -> core.runtimeInstallations().requireLegacyConstruction(key.type(), key.name()));
            require(core.runtimeInstallations().records().get(key).state() == LocalInstallationIndex.State.ACTIVE,
                    "Retirement erased durable ownership");
            fixture.unchanged();
        }
        baseline.verify(core, template);
        JsonObject report = new JsonObject();
        report.addProperty("status", "PASS");
        report.addProperty("key", key.type() + ":" + key.name());
        report.addProperty("completeComplexSavedGraphVerified", true);
        report.addProperty("activeRecordMatchesFixedArchive", true);
        report.addProperty("exactIdentityPublishedOnce", true);
        report.addProperty("actualBoBatchExcludesPublishedMap", true);
        report.addProperty("directLegacyWritesRejected", true);
        report.addProperty("closeWithdrawsAndReleasesAllConsumers", true);
        report.addProperty("durableOwnershipSurvivesRetirement", true);
        report.addProperty("sourceAndOriginalGraphUnchanged", true);
        report.addProperty("scope", "First installation into an already identified isolated world; no replacement, restart, gameplay or UI acceptance");
        return report;
    }

    static JsonObject runReplacement(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path directory) throws IOException {
        guard(core, template, binding, freshCheck, directory);
        Files.createDirectory(directory);
        ExtensionRegistry registry = ((FPSMatch) ModList.get().getModContainerById("fpsmatch").orElseThrow().getMod()).editorRegistry();
        Baseline baseline = new Baseline(core, template);
        var recordsBefore = Map.copyOf(core.runtimeInstallations().records());
        InstallationPlan.Key key = new InstallationPlan.Key(CSDeathMatchMap.TYPE, freshName());
        try (Fixture a = fixture(directory.resolve("source-a"), registry, graph(registry, "complex"));
             Fixture b = fixture(directory.resolve("source-b"), registry, graph(registry, "unreferenced-return"));
             InstallationBundle<BoDmRuntimeEncoding> bundleA = InstallationBundle.capture(a.access, a.prepared, registry,
                     directory.resolve("a.zip"), directory.resolve("check-a"), new WindowsFileIdentityProvider(), () -> false);
             InstallationBundle<BoDmRuntimeEncoding> bundleB = InstallationBundle.capture(b.access, b.prepared, registry,
                     directory.resolve("b.zip"), directory.resolve("check-b"), new WindowsFileIdentityProvider(), () -> false)) {
            InstallationPlan planA = bundleA.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions());
            InstallationPlan planB = bundleB.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions());
            require(!bundleA.bytes().equals(bundleB.bytes()), "Replacement requires distinct complete inputs");
            NativeMapFactories.Candidate active = core.runtimeInstallations().install(core, registry, bundleA, planA,
                    binding, freshCheck.get(), UUID.randomUUID(), () -> false);
            try {
                CSDeathMatchMap oldMap = (CSDeathMatchMap) active.map();
                RuntimeMapLease oldLease = active.lease();
                var oldRecord = core.runtimeInstallations().records().get(key);
                List<RuntimeItemTemplates.Template> oldHandles = new ArrayList<>();
                List<RuntimeShop<?>> oldShops = new ArrayList<>();
                verify(oldMap, a.prepared.value(), binding, oldHandles, oldShops, "complex");
                var oldTeams = List.copyOf(oldMap.getMapTeams().getTeamsWithSpectator());
                List<CapabilityMap<?, ?>> oldConsumers = new ArrayList<>();
                oldConsumers.add(oldMap.getCapabilityMap());
                oldTeams.forEach(team -> oldConsumers.add(team.getCapabilityMap()));
                var before = Map.copyOf(core.runtimeInstallations().records());
                NativeMapFactories.Candidate exactOld = active;
                int[] nested = {0};
                WorldBindingCheckResult check = freshCheck.get();
                Throwable early = caughtChecked(() -> core.runtimeInstallations().replace(core, registry, bundleB, planB,
                        oldRecord, exactOld, binding, check, UUID.randomUUID(), () -> {
                            core.requireInstalledRuntimeMap(oldMap, oldLease, key);
                            expectLease("busy", () -> core.runtimeInstallations().install(core, registry, null, null, null, null, null, null));
                            expectLease("busy", () -> core.requireUnoccupiedMapName(key.type(), freshName()));
                            nested[0]++;
                            return true;
                        }));
                require(early instanceof net.ptcrys.fpsmatch.editor.core.resources.ResourceValidationCancelledException
                        && nested[0] == 1, "Replacement first cancellation/reentry differs");
                RuntimeException marker = new RuntimeException("Q81 exact pre-CAS callback");
                WorldBindingCheckResult callbackCheck = freshCheck.get();
                Throwable callbackFailure = caughtChecked(() -> core.runtimeInstallations().replace(core, registry, bundleB,
                        planB, oldRecord, exactOld, binding, callbackCheck, UUID.randomUUID(), () -> {
                            core.requireInstalledRuntimeMap(oldMap, oldLease, key);
                            if (Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(frame ->
                                    frame.getClassName().endsWith("MinecraftRuntimeInstallations$Attempt")
                                            && frame.getMethodName().equals("begin"))) throw marker;
                            return false;
                        }));
                require(callbackFailure == marker, "Replacement pre-CAS exception identity differs");
                WorldBindingCheckResult confirmedCheck = freshCheck.get();
                Throwable confirmedCancel = caughtChecked(() -> core.runtimeInstallations().replace(core, registry, bundleB,
                        planB, oldRecord, exactOld, binding, confirmedCheck, UUID.randomUUID(), () -> {
                            core.requireInstalledRuntimeMap(oldMap, oldLease, key);
                            return Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(frame ->
                                    frame.getClassName().endsWith("MinecraftRuntimeInstallations$Attempt") && frame.getMethodName().equals("begin"));
                        }));
                Throwable cancelled = confirmedCancel instanceof java.io.UncheckedIOException wrapper ? wrapper.getCause() : confirmedCancel;
                require(cancelled instanceof net.ptcrys.fpsmatch.editor.core.resources.ResourceValidationCancelledException,
                        "Replacement confirmed pre-CAS cancellation differs");
                int[] wrongCallbacks = {0};
                var wrongRecord = new LocalInstallationIndex.Record(oldRecord.plan(), LocalInstallationIndex.State.PREPARED,
                        oldRecord.bundle(), oldRecord.previous());
                Throwable wrong = caughtChecked(() -> core.runtimeInstallations().replace(core, registry, bundleB, planB,
                        wrongRecord, exactOld, binding, check, UUID.randomUUID(), () -> { wrongCallbacks[0]++; return false; }));
                require(wrong instanceof ProjectStorageException storage && storage.code() == ProjectStorageException.Code.CONFLICT
                        && wrongCallbacks[0] == 0, "Wrong replacement record reached callbacks");
                try (NativeMapFactories.Candidate unrelated = NativeMapFactories.construct(registry, BoDmRuntimeFactory.ID,
                        a.prepared, core, binding, freshCheck.get(), freshName(), () -> false)) {
                    expectLease("invalid_input", () -> core.runtimeInstallations().replace(core, registry, bundleB, planB,
                            oldRecord, unrelated, binding, check, UUID.randomUUID(), () -> { wrongCallbacks[0]++; return false; }));
                    require(wrongCallbacks[0] == 0, "Wrong old candidate reached callbacks");
                }
                require(before.equals(core.runtimeInstallations().records()), "Preparation failure changed old records");
                core.requireInstalledRuntimeMap(oldMap, oldLease, key);
                verify(oldMap, a.prepared.value(), binding, new ArrayList<>(), new ArrayList<>(), "complex");
                UUID request = UUID.randomUUID();
                active = core.runtimeInstallations().replace(core, registry, bundleB, planB, oldRecord, exactOld,
                        binding, freshCheck.get(), request, () -> false);
                var recordB = core.runtimeInstallations().records().get(key);
                require(recordB.state() == LocalInstallationIndex.State.ACTIVE && recordB.plan().equals(planB)
                        && recordB.bundle().equals(bundleB.bytes())
                        && recordB.previous().equals(new LocalInstallationIndex.Previous(planA, bundleA.bytes())),
                        "Replacement did not retain both exact inputs after ACTIVE");
                require(core.runtimeInstallations().lookupRequest(request).status() == LocalProjectStore.RequestStatus.PUBLISHED,
                        "Replacement CAS receipt absent");
                expectLease("closed", oldLease::requireOpen);
                for (var consumer : oldConsumers) require(consumer.isClosed() && consumer.values().isEmpty(), "Old consumer retained");
                for (var handle : oldHandles) require(caught(handle::get) instanceof RuntimeItemException, "Old template retained");
                for (var shop : oldShops) require(caught(shop::getStartMoney) instanceof RuntimeItemException, "Old shop retained");
                CSDeathMatchMap newMap = (CSDeathMatchMap) active.map();
                require(newMap != oldMap && newMap.mapName.equals(oldMap.mapName), "Final same-name replacement identity differs");
                core.requireInstalledRuntimeMap(newMap, active.lease(), key);
                verify(newMap, b.prepared.value(), binding, new ArrayList<>(), new ArrayList<>(), "unreferenced-return");
                for (var team : oldTeams) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName())
                        != team.getPlayerTeam(), "Old scoreboard identity survived replacement");
                try (InstallationBundle<BoDmRuntimeEncoding> previous = core.runtimeInstallations().reopenPreviousBundle(key,
                        registry, BoDmRuntimeEncoding.class, directory.resolve("retained-a.zip"), directory.resolve("reopened-a"), () -> false)) {
                    require(previous.bytes().equals(bundleA.bytes()), "Previous archive bytes differ");
                    require(previous.plan(planA.installationId(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions()).equals(planA),
                            "Previous full provenance differs");
                }
                InstallationPlan planC = bundleA.plan(UUID.randomUUID(), key, BoDmRuntimeFactory.ID, "1.20.1", binding.dimensions());
                NativeMapFactories.Candidate exactB = active;
                active = core.runtimeInstallations().replace(core, registry, bundleA, planC, recordB, exactB,
                        binding, freshCheck.get(), UUID.randomUUID(), () -> false);
                var recordC = core.runtimeInstallations().records().get(key);
                require(recordC.previous().equals(new LocalInstallationIndex.Previous(planB, bundleB.bytes()))
                        && recordC.plan().equals(planC), "Continuous replacement did not retain immediate previous input");
                verify((CSDeathMatchMap) active.map(), a.prepared.value(), binding, new ArrayList<>(), new ArrayList<>(), "complex");
                active.close();
                try (InstallationBundle<BoDmRuntimeEncoding> previous = core.runtimeInstallations().reopenPreviousBundle(key,
                        registry, BoDmRuntimeEncoding.class, directory.resolve("retained-b.zip"), directory.resolve("reopened-b"), () -> false)) {
                    active = core.runtimeInstallations().resumePrevious(core, registry, previous, recordC,
                            binding, freshCheck.get(), UUID.randomUUID(), () -> false);
                    verify((CSDeathMatchMap) active.map(), b.prepared.value(), binding, new ArrayList<>(), new ArrayList<>(), "unreferenced-return");
                    var recovered = core.runtimeInstallations().records().get(key);
                    require(recovered.plan().equals(planB) && recovered.bundle().equals(bundleB.bytes())
                            && recovered.previous().equals(new LocalInstallationIndex.Previous(planC, bundleA.bytes())),
                            "Previous recovery failed to exchange and retain both full inputs");
                }
                a.unchanged(); b.unchanged();
            } finally { active.close(); }
        }
        baseline.verify(core, template);
        recordsBefore.forEach((existingKey, value) -> require(value.equals(core.runtimeInstallations().records().get(existingKey)),
                "Replacement changed unrelated installation"));
        JsonObject report = new JsonObject();
        report.addProperty("status", "PASS");
        report.addProperty("type", key.type()); report.addProperty("name", key.name());
        for (String fact : List.of("preparationPreservesLiveA", "earlyAndConfirmedPreCasCancellation", "exactCallbackFailure",
                "firstCallbackReentryBusy", "wrongRecordAndCandidateBeforeCallbacks", "sameFinalNameFullComplexReplacement",
                "oldConsumersAndTemplatesRetired", "activeRetainsBothCertifiedInputs", "continuousReplacementKeepsImmediatePrevious",
                "explicitPreviousRecoveryWithFreshPhysicalCheck", "unrelatedRecordsAndSourceAndOriginalGraphUnchanged")) report.addProperty(fact, true);
        report.addProperty("scope", "Actual complete DM online replacement and explicit old-input recovery in this JVM; no interrupted/restart replacement, retirement failure, UI or gameplay acceptance");
        return report;
    }

    static StopCandidate retainForStop(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path directory) throws IOException {
        guard(core, template, binding, freshCheck, directory);
        ExtensionRegistry registry = ((FPSMatch) ModList.get().getModContainerById("fpsmatch")
                .orElseThrow().getMod()).editorRegistry();
        Files.createDirectory(directory);
        NativeMapFactories.Candidate candidate = null;
        try (Fixture fixture = fixture(directory.resolve("complex"), registry, graph(registry, "complex"))) {
            candidate = NativeMapFactories.construct(registry, BoDmRuntimeFactory.ID, fixture.prepared,
                    core, binding, freshCheck.get(), freshName(), () -> false);
            CSDeathMatchMap map = (CSDeathMatchMap) candidate.map();
            List<RuntimeItemTemplates.Template> handles = new ArrayList<>();
            List<RuntimeShop<?>> shops = new ArrayList<>();
            verify(map, fixture.prepared.value(), binding, handles, shops, "complex");
            fixture.unchanged();
            return new StopCandidate(core, candidate, map, handles, shops, fixture.directory, fixture.files);
        } catch (IOException | RuntimeException | Error failure) {
            if (candidate != null) try { candidate.close(); }
            catch (RuntimeException | Error cleanup) { if (failure != cleanup) failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /** Exact identities retained solely until the real production stop has retired them. */
    static final class StopCandidate {
        private final FPSMCore core;
        private final NativeMapFactories.Candidate candidate;
        private final RuntimeMapLease lease;
        private final CSDeathMatchMap map;
        private final List<ServerTeam> roster;
        private final List<CapabilityMap<?, ?>> containers = new ArrayList<>();
        private final List<RuntimeItemTemplates.Template> handles;
        private final List<RuntimeShop<?>> shops;
        private final Path directory;
        private final Map<Path, byte[]> files;
        StopCandidate(FPSMCore core, NativeMapFactories.Candidate candidate, CSDeathMatchMap map,
                List<RuntimeItemTemplates.Template> handles, List<RuntimeShop<?>> shops,
                Path directory, Map<Path, byte[]> files) {
            this.core = core; this.candidate = candidate; this.lease = candidate.lease(); this.map = map;
            this.handles = List.copyOf(handles); this.shops = List.copyOf(shops);
            this.directory = directory; this.files = files;
            roster = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
            containers.add(map.getCapabilityMap());
            roster.forEach(team -> containers.add(team.getCapabilityMap()));
            require(roster.size() == 3 && !handles.isEmpty() && shops.size() == 2, "Incomplete retained DM");
        }
        List<PlayerTeam> scoreboardTeams() { return roster.stream().map(ServerTeam::getPlayerTeam).toList(); }
        JsonObject assertOpen() {
            lease.requireOpen();
            require(candidate.map() == map && candidate.lease() == lease && map.hasRuntimeOwnership(), "Retained candidate changed");
            require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(value -> value == map), "Stop candidate published");
            for (var container : containers) require(!container.isClosed(), "Retained consumer closed early");
            for (ServerTeam team : roster) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName())
                    == team.getPlayerTeam() && team.getPlayerTeam().getPlayers().isEmpty(), "Retained scoreboard changed");
            for (var shop : shops) shop.getStartMoney();
            JsonObject result = new JsonObject();
            result.addProperty("status", "OPEN");
            result.addProperty("mapName", map.getMapName());
            result.addProperty("completeComplexSavedGraphVerified", true);
            result.addProperty("candidateNeverPublished", true);
            result.addProperty("consumerContainers", containers.size());
            result.addProperty("templateHandles", handles.size());
            result.addProperty("shops", shops.size());
            JsonArray teams = new JsonArray();
            for (var team : roster) teams.add(team.getFixedName());
            result.add("scoreboardTeams", teams);
            return result;
        }
        JsonObject assertStopped() throws IOException {
            require(!core.isActive(), "Core still active at retirement observation");
            expectLease("closed", candidate::map); expectLease("closed", candidate::preparation);
            expectLease("closed", candidate::lease); expectLease("closed", lease::requireOpen);
            for (var container : containers) require(container.isClosed() && container.values().isEmpty(), "Core stop retained consumer");
            for (var team : roster) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == null,
                    "Core stop retained exact candidate scoreboard team");
            for (var handle : handles) {
                Throwable failure = caught(() -> {
                    ItemStack stack = handle.get();
                    try { /* If unexpectedly open, this diagnostic still owns this copy. */ }
                    finally { if (stack != ItemStack.EMPTY) stack.invalidateCaps(); }
                });
                require(failure instanceof RuntimeItemException && failure.getMessage().equals("editor:runtime_items/closed"), "Core stop retained template owner");
            }
            for (var shop : shops) {
                Throwable failure = caught(shop::getStartMoney);
                require(failure instanceof RuntimeItemException && failure.getMessage().equals("editor:runtime_items/closed"), "Core stop retained runtime shop");
            }
            for (var entry : files.entrySet()) require(Arrays.equals(entry.getValue(), Files.readAllBytes(entry.getKey())), "Stop changed saved source bytes");
            try (var paths = Files.walk(directory)) {
                Set<Path> expected = new HashSet<>(files.keySet()); expected.add(directory.resolve(".editor.lock"));
                require(new HashSet<>(paths.filter(Files::isRegularFile).toList()).equals(expected), "Stop changed saved source file set");
            }
            // Only after observing production retirement may the diagnostic repeat close.
            candidate.close(); candidate.close();
            JsonObject result = new JsonObject();
            result.addProperty("status", "PASS");
            result.addProperty("retiredByActualCoreStopBeforeDiagnosticClose", true);
            result.addProperty("allCandidateAndLeaseEntrypointsClosed", true);
            result.addProperty("consumerContainersClosedAndEmpty", containers.size());
            result.addProperty("scoreboardTeamsRemoved", roster.size());
            result.addProperty("retainedTemplateHandlesClosed", handles.size());
            result.addProperty("retainedShopsClosed", shops.size());
            result.addProperty("savedSourceBytesAndFileSetUnchanged", true);
            result.addProperty("repeatedCloseIdempotent", true);
            return result;
        }
    }

    static JsonObject run(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
                          java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path projectDirectory) throws IOException {
        guard(core, template, binding, freshCheck, projectDirectory);
        ExtensionRegistry registry = ((FPSMatch) ModList.get().getModContainerById("fpsmatch")
                .orElseThrow().getMod()).editorRegistry();
        require(registry.find(NativeMapFactories.KIND, BoDmRuntimeFactory.ID).isPresent(), "Actual BO factory absent");
        require(registry.find(SavedRuntimeAdapters.KIND, BoDmSavedRuntimeAdapter.ID).isPresent(), "Actual BO adapter absent");
        require(binding.dimensions().get(MAIN).equals(id("minecraft:overworld"))
                && binding.dimensions().get(SECONDARY).equals(id("minecraft:the_nether")), "Two explicit nonidentity mappings required");
        Files.createDirectory(projectDirectory);
        require(projectDirectory.toRealPath().equals(projectDirectory), "Noncanonical created project");
        Baseline baseline = new Baseline(core, template);
        JsonArray cases = new JsonArray();
        for (String variant : List.of("default", "complex", "unreferenced-return", "zero-slots")) {
            ObjectGraph graph = graph(registry, variant);
            JsonObject entry = new JsonObject();
            try (Fixture fixture = fixture(projectDirectory.resolve(variant), registry, graph)) {
                WorldBindingCheckResult check = freshCheck.get();
                // Zero authored slots are padded during preparation and use the same native lifecycle.
                exercise(core, binding, check, registry, fixture, variant);
                if (variant.equals("complex")) entry.add("faults", RuntimeDmFactoryFaultProbe.run(
                        core, registry, fixture.access(), fixture.prepared(), binding, freshCheck));
                fixture.unchanged();
            }
            baseline.verify(core, template);
            entry.addProperty("case", variant); entry.addProperty("status", "PASS");
            cases.add(entry);
        }
        JsonObject report = new JsonObject(); report.addProperty("status", "PASS"); report.add("cases", cases);
        report.addProperty("scope", "Actual registry, normal saved graph preparation, complete native BO candidate construction and close; no installation or gameplay");
        report.addProperty("unusedChangeObservation", "Prepared companion/required closure and successful production verification; private unreferenced runtime module is not publicly observable");
        report.addProperty("returnGoodsFolding", "Distinct legal saved ReturnGoods UUID roots fold to one module name; duplicate dispatch identities are checked, original root UUID recovery is not claimed");
        return report;
    }

    private static void exercise(FPSMCore core, WorldBinding binding, WorldBindingCheckResult check,
                                 ExtensionRegistry registry, Fixture fixture, String variant) {
        String runtimeName = freshName();
        var candidate = NativeMapFactories.construct(registry, BoDmRuntimeFactory.ID, fixture.prepared,
                core, binding, check, runtimeName, () -> false);
        CSDeathMatchMap map = (CSDeathMatchMap) candidate.map();
        RuntimeMapLease lease = candidate.lease();
        List<RuntimeItemTemplates.Template> handles = new ArrayList<>();
        List<RuntimeShop<?>> shops = new ArrayList<>();
        List<CapabilityMap<?, ?>> containers = new ArrayList<>();
        List<ServerTeam> roster = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
        containers.add(map.getCapabilityMap());
        roster.forEach(team -> containers.add(team.getCapabilityMap()));
        try {
            require(candidate.preparation() == fixture.prepared && candidate.map() == map && candidate.lease() == lease,
                    "Candidate map/preparation/lease identity differs");
            lease.requireOpen();
            require(map.hasRuntimeOwnership() && map.getMapName().equals(runtimeName)
                    && !runtimeName.equals(fixture.prepared.value().mapName()), "Runtime name/ownership differs");
            require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(value -> value == map), "Candidate published into GAMES");
            expectLease("owned_definition", map::requireLegacyPersistence);
            verify(map, fixture.prepared.value(), binding, handles, shops, variant);
        } finally { candidate.close(); }
        candidate.close();
        expectLease("closed", candidate::map); expectLease("closed", candidate::preparation);
        expectLease("closed", candidate::lease); expectLease("closed", lease::requireOpen);
        require(map.hasRuntimeOwnership(), "Retirement erased permanent ownership");
        expectLease("owned_definition", map::requireLegacyPersistence);
        for (CapabilityMap<?, ?> container : containers) require(container.isClosed() && container.values().isEmpty(), "Consumer not closed");
        for (ServerTeam team : roster) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == null, "Candidate scoreboard team retained");
        for (var handle : handles) {
            Throwable failure = caught(handle::get);
            require(failure instanceof RuntimeItemException && "editor:runtime_items/closed".equals(failure.getMessage()), "Retained template remains usable");
        }
        for (RuntimeShop<?> shop : shops) {
            Throwable failure = caught(shop::getStartMoney);
            require(failure instanceof RuntimeItemException && "editor:runtime_items/closed".equals(failure.getMessage()), "Retained shop remains usable");
        }
    }

    private static void verify(CSDeathMatchMap map, BoDmRuntimeEncoding encoding, WorldBinding binding,
                               List<RuntimeItemTemplates.Template> handles, List<RuntimeShop<?>> shops, String variant) {
        JsonObject definition = json(encoding.definitionBytes()).getAsJsonObject("data");
        require(map.getServerLevel().dimension().location().toString().equals(binding.dimensions().get(encoding.dimension()).toString()), "Root dimension not mapped");
        area(map.getMapArea(), definition.getAsJsonObject("mapArea"));
        JsonObject cfg = json(encoding.configBytes()), actualCfg = new JsonObject();
        require(map.settings().size() == 15 && cfg.size() == 15, "Complete 15 settings required");
        for (Setting<?> setting : map.settings()) {
            JsonElement expected = cfg.get(setting.getConfigName());
            var decoded = setting.codec().parse(JsonOps.INSTANCE, expected);
            require(decoded.error().isEmpty() && decoded.result().isPresent()
                    && Objects.equals(setting.get(), decoded.result().orElseThrow()), "Typed setting differs: " + setting.getConfigName());
            actualCfg.add(setting.getConfigName(), setting.toJson());
        }
        require(actualCfg.equals(cfg), "Actual complete configuration differs");
        JsonElement end = definition.getAsJsonObject("capabilities").get("GameEndTeleportCapability");
        var ending = map.getCapabilityMap().get(GameEndTeleportCapability.class).orElseThrow().getPoint();
        if (end.isJsonPrimitive()) require(ending == null, "Default ending invented");
        else point(ending, end.getAsJsonObject(), binding);
        Map<String, ListenerModule> identities = new HashMap<>();
        JsonObject expectedTeams = definition.getAsJsonObject("teams");
        require(map.getMapTeams().getTeamsWithSpectator().size() == 3, "Exact team roster required");
        for (String teamName : List.of("ct", "t", "spectator")) {
            ServerTeam team = map.getMapTeams().getTeamByName(teamName).orElseThrow();
            require(team.getCapabilityMap().getHolder() == team, "Foreign team capability holder");
            JsonObject capabilities = expectedTeams.getAsJsonObject(teamName).getAsJsonObject("capabilities");
            JsonArray spawns = capabilities.getAsJsonArray("SpawnPointCapability");
            var points = team.getCapabilityMap().get(SpawnPointCapability.class).orElseThrow().getSpawnPointsData();
            require(points.size() == spawns.size(), "Spawn order/count differs");
            for (int i = 0; i < points.size(); i++) point(points.get(i), spawns.get(i).getAsJsonObject(), binding);
            if (teamName.equals("spectator")) continue;
            RuntimeKitTemplates kits = team.getCapabilityMap().get(StartKitsCapability.class).orElseThrow().runtimeKits().orElseThrow();
            JsonArray kitExpected = capabilities.getAsJsonArray("StartKitsCapability");
            JsonArray normalizedKits = new JsonArray(); kitExpected.forEach(item -> normalizedKits.add(normalizedItem(item)));
            require(kits.toJson().equals(normalizedKits), "Complete kit JSON/order differs"); handles.addAll(kits.templates());
            var capability = team.getCapabilityMap().get(ShopCapability.class).orElseThrow();
            RuntimeShop<?> shop = capability.runtimeShop().orElseThrow(); shops.add(shop);
            JsonObject expectedShop = capabilities.getAsJsonObject("ShopCapability");
            require(capability.getShop() == shop && capability.isInitialized() && capability.getShopTypeId().equals("cs")
                    && shop.getName().equals(teamName) && shop.enumClass == ItemType.class
                    && shop.getEnums().equals(List.of(ItemType.values())) && shop.getPlayersData().isEmpty()
                    && shop.getStartMoney() == expectedShop.get("defaultMoney").getAsInt()
                    && capability.getStartMoney() == shop.getStartMoney(), "Managed shop metadata differs");
            JsonArray areas = expectedShop.getAsJsonArray("areas"); require(shop.getAreas().size() == areas.size(), "Shop area count differs");
            for (int i = 0; i < areas.size(); i++) area(shop.getAreas().get(i), areas.get(i).getAsJsonObject());
            var slots = shop.getShopDataByRaw();
            require(slots.size() == 5, "Shop categories incomplete");
            for (ItemType category : ItemType.values()) {
                JsonArray expected = expectedShop.getAsJsonObject("shopData").getAsJsonArray(category.name());
                var actual = slots.get(category); require(actual != null && actual.size() == 5 && expected.size() == 5, "Five ordered slots required");
                for (int i = 0; i < 5; i++) {
                    require(actual.get(i) instanceof RuntimeShopSlot, "Non-runtime slot"); RuntimeShopSlot slot = (RuntimeShopSlot) actual.get(i);
                    JsonObject wanted = expected.get(i).getAsJsonObject();
                    require(slot.isDefinitionFrozen() && slot.getIndex() == i && slot.getDefaultCost() == wanted.get("defaultCost").getAsInt()
                            && slot.getMaxBuyCount() == wanted.get("maxBuyCount").getAsInt()
                            && slot.getGroupId() == wanted.get("groupId").getAsInt(), "Slot scalar/order differs");
                    RuntimeItemTemplates.Template handle = slot.currentTemplate(); handles.add(handle);
                    require(observe(handle).equals(normalizedItem(wanted.get("ItemStack"))), "Full slot item JSON differs");
                    List<String> dispatch = new ArrayList<>(); wanted.getAsJsonArray("listenerModule").forEach(value -> dispatch.add(value.getAsString()));
                    dispatch.sort(Comparator.comparingInt((String name) -> name.equals("returnGoods") ? 5 : 1).reversed());
                    var modules = slot.getListenerModules(); require(modules.size() == dispatch.size(), "Listener count differs");
                    for (int j = 0; j < dispatch.size(); j++) {
                        String name = dispatch.get(j); ListenerModule module = modules.get(j);
                        require(module.getName().equals(name), "Listener priority/order differs");
                        ListenerModule prior = identities.putIfAbsent(name, module); require(prior == null || prior == module, "Listener identity not shared");
                        if (name.equals("returnGoods")) require(module instanceof ReturnGoodsModule, "Wrong private ReturnGoods type");
                        else {
                            require(module instanceof RuntimeChangeItemModule, "Wrong Change type");
                            var change = (RuntimeChangeItemModule) module;
                            JsonObject companion = json(encoding.listenerDefinitions().get(name)).getAsJsonObject("data");
                            require(change.defaultCost() == companion.get("defaultCost").getAsInt()
                                    && change.changedCost() == companion.get("changedCost").getAsInt(), "Change costs differ");
                            require(observe(change.defaultTemplate()).equals(normalizedItem(companion.get("defaultItem")))
                                    && observe(change.changedTemplate()).equals(normalizedItem(companion.get("changedItem"))), "Full Change item JSON differs");
                            handles.add(change.defaultTemplate()); handles.add(change.changedTemplate());
                        }
                    }
                }
            }
        }
        if (variant.equals("complex") || variant.equals("unreferenced-return")) {
            require(encoding.listenerDefinitions().size() == 2 && encoding.requiredListeners().contains("editor_change_" + UNUSED), "Unused Change companion lost");
            require(encoding.requiredListeners().contains("returnGoods"), "Unreferenced/used ReturnGoods closure lost");
            if (variant.equals("complex")) require(identities.size() == 2, "Dispatch identity coverage differs");
        }
    }

    private static ObjectGraph graph(ExtensionRegistry registry, String variant) {
        ObjectGraph defaults = (ObjectGraph) DocumentTypeCatalog.activate(registry).find(BoMapValues.DM_DOCUMENT).orElseThrow().create();
        ObjectCatalog catalog = ObjectCatalog.activate(registry);
        List<ObjectNode> nodes = new ArrayList<>(); Map<String, UUID> teams = new LinkedHashMap<>(); List<UUID> shopIds = new ArrayList<>();
        boolean complex = variant.equals("complex") || variant.equals("unreferenced-return");
        JsonObject config = BoSettingsCodec.defaults(Holder.CS_DEATH_MATCH_MAPS).toJson().toJson().getAsJsonObject();
        if (complex) {
            for (String key : config.keySet()) {
                JsonPrimitive primitive = config.getAsJsonPrimitive(key);
                if (primitive.isBoolean()) config.addProperty(key, !primitive.getAsBoolean());
                else if (primitive.isString()) config.addProperty(key, "q79_" + key);
                else config.addProperty(key, key.equals("minAssistDamageRatio") ? .625 : primitive.getAsInt() + 37);
            }
        }
        var settings = BoSettingsCodec.decode(Holder.CS_DEATH_MATCH_MAPS, ExactJson.freeze(config)).settings().orElseThrow();
        int slotIndex = 0;
        for (ObjectNode node : defaults.nodes()) {
            String role = node.role().toString(); Object value = node.value().content();
            if (variant.equals("zero-slots") && (role.equals("blockoffensive:slot") || role.equals("fpsmatch:slot_item"))) continue;
            if (node.id().equals(defaults.rootId())) value = new BoMapRoot(Holder.CS_DEATH_MATCH_MAPS, "q79_source", MAIN, OptionalInt.empty(), settings);
            else if (value instanceof MapTeam team) teams.put(team.name(), node.id());
            else if (value instanceof MapShop) { shopIds.add(node.id()); if (complex) value = new MapShop("source_" + (shopIds.size() == 1 ? "ct" : "t"), shopIds.size() == 1 ? 1357 : 2468); }
            else if (value instanceof MapArea old) value = complex ? areaValue(MAIN, 91, 80, 71, -9, -8, -7) : new MapArea(MAIN, old.corners());
            else if (complex && value instanceof BoShopSlot slot) {
                value = new BoShopSlot(slot.category(), 1001 + slotIndex, 51 + slotIndex, 201 + slotIndex,
                        variant.equals("unreferenced-return") ? List.of() : slotIndex == 0 ? List.of(CHANGE, RETURN_A, RETURN_B) : slotIndex % 7 == 0 ? List.of(CHANGE) : List.of());
                slotIndex++;
            } else if (complex && role.equals("fpsmatch:slot_item")) value = item(slotIndex % 3);
            EditorId type = role.equals("fpsmatch:slot_item") && complex
                    ? (value instanceof EmptyItem ? MapDomainValues.EMPTY_ITEM : BasicItemModules.VANILLA_ITEM) : node.value().typeId();
            nodes.add(capture(catalog, node.id(), node.parent(), node.role(), type, value));
        }
        if (complex) {
            int t = 0;
            for (var team : teams.entrySet()) {
                add(catalog, nodes, team.getValue(), "fpsmatch:spawn", SpatialValues.POINT, pointValue(MAIN, 1.25 + t, 65.5, -3.75, 19.25, 102.5));
                add(catalog, nodes, team.getValue(), "fpsmatch:spawn", SpatialValues.POINT, pointValue(SECONDARY, -8.125, 70.75 + t, 4.5, -179.75, -112.25));
                if (team.getKey().equals("ct")) for (Object value : List.of(EmptyItem.INSTANCE, item(1), EmptyItem.INSTANCE, item(1))) addItem(catalog, nodes, team.getValue(), "fpsmatch:kit", value);
                if (team.getKey().equals("t")) addItem(catalog, nodes, team.getValue(), "fpsmatch:kit", item(2));
                t++;
            }
            add(catalog, nodes, defaults.rootId(), "fpsmatch:ending", SpatialValues.POINT, pointValue(SECONDARY, .125, 80.5, -20.25, 11.5, 93.75));
            for (UUID shop : shopIds) {
                add(catalog, nodes, shop, "fpsmatch:shop_area", SpatialValues.AREA, areaValue(MAIN, 7, 8, 9, -1, -2, -3));
                add(catalog, nodes, shop, "fpsmatch:shop_area", SpatialValues.AREA, areaValue(MAIN, 17, 18, 19, 11, 12, 13));
            }
            nodes.add(capture(catalog, RETURN_A, Optional.of(defaults.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.INSTANCE));
            nodes.add(capture(catalog, RETURN_B, Optional.of(defaults.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.INSTANCE));
            for (UUID change : List.of(CHANGE, UNUSED)) {
                boolean first = change.equals(CHANGE);
                nodes.add(capture(catalog, change, Optional.of(defaults.rootId()), id("fpsmatch:listener"), MapDomainValues.CHANGE_ITEM, new ChangeShopItem(first ? 73 : 83, first ? 137 : 183)));
                addItem(catalog, nodes, change, "fpsmatch:default_item", first ? item(1) : EmptyItem.INSTANCE);
                addItem(catalog, nodes, change, "fpsmatch:changed_item", first ? item(2) : new BasicItem(id("minecraft:diamond"), 5, OptionalInt.empty()));
            }
        }
        return new ObjectGraph(defaults.rootId(), nodes);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ObjectNode capture(ObjectCatalog catalog, UUID uuid, Optional<UUID> parent, EditorId role, EditorId type, Object value) {
        return catalog.capture(uuid, parent, role, type, (Class) value.getClass(), value);
    }
    private static void add(ObjectCatalog catalog, List<ObjectNode> nodes, UUID parent, String role, EditorId type, Object value) {
        nodes.add(capture(catalog, UUID.randomUUID(), Optional.of(parent), id(role), type, value));
    }
    private static void addItem(ObjectCatalog catalog, List<ObjectNode> nodes, UUID parent, String role, Object value) {
        add(catalog, nodes, parent, role, value instanceof EmptyItem ? MapDomainValues.EMPTY_ITEM : BasicItemModules.VANILLA_ITEM, value);
    }
    private static Object item(int choice) {
        return choice == 0 ? EmptyItem.INSTANCE : choice == 1 ? new BasicItem(id("minecraft:apple"), 3, OptionalInt.empty())
                : new BasicItem(id("minecraft:iron_helmet"), 1, OptionalInt.of(7));
    }
    private static MapArea areaValue(EditorId dimension, int x, int y, int z, int a, int b, int c) {
        return new MapArea(dimension, new BoxCorners(new IntPosition(x, y, z), new IntPosition(a, b, c)));
    }
    private static MapPoint pointValue(EditorId dimension, double x, double y, double z, double yaw, double pitch) {
        return new MapPoint(dimension, BigDecimal.valueOf(x), BigDecimal.valueOf(y), BigDecimal.valueOf(z), BigDecimal.valueOf(yaw), BigDecimal.valueOf(pitch));
    }
    private static Fixture fixture(Path directory, ExtensionRegistry registry, ObjectGraph graph) throws IOException {
        LocalProjectStore store = LocalProjectStore.create(directory);
        try {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Q79 complete DM", Map.of(), Map.of(), Map.of(), null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 4)) {
                require(!session.protectedMode(), "Actual registry project protected");
                session.createWithValue(DOCUMENT, BoMapValues.DM_DOCUMENT, ObjectGraph.class, "Q79 DM", graph);
                session.enqueueSave(access.prepare(session.captureSave(Set.of(DOCUMENT))));
                var job = session.dispatchSave().orElseThrow().job().orElseThrow();
                require(session.completeSave(job, access.publish(job)), "Normal save not confirmed");
            }
            LoadedProject source = access.readValidated(registry, () -> false);
            PreparedRuntime<BoDmRuntimeEncoding> prepared = access.prepareValidatedRuntime(source, registry, DOCUMENT,
                    BoDmSavedRuntimeAdapter.ID, BoDmRuntimeEncoding.class, () -> false);
            Map<Path, byte[]> files = new LinkedHashMap<>();
            try (var paths = Files.walk(directory)) {
                // Windows denies reads through another handle while this store owns its lock.
                // The complete filename inventory still includes this exact lock below.
                for (Path path : paths.filter(Files::isRegularFile).toList())
                    if (!path.equals(directory.resolve(".editor.lock"))) files.put(path, Files.readAllBytes(path));
            }
            return new Fixture(directory, store, access, source, prepared, source.documentBytes(DOCUMENT), files);
        } catch (IOException | RuntimeException | Error failure) {
            try { store.close(); } catch (IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }
    private record Fixture(Path directory, LocalProjectStore store, LocalProjectAccess access, LoadedProject source,
                           PreparedRuntime<BoDmRuntimeEncoding> prepared, byte[] bytes, Map<Path, byte[]> files) implements AutoCloseable {
        void unchanged() throws IOException {
            require(prepared.source() == source && source.saved().equals(store.load()) && source.saved().equals(access.read().saved())
                    && Arrays.equals(bytes, source.documentBytes(DOCUMENT)) && Arrays.equals(bytes, access.read().documentBytes(DOCUMENT)), "Saved source/commit changed");
            for (var entry : files.entrySet()) require(Arrays.equals(entry.getValue(), Files.readAllBytes(entry.getKey())), "Saved project file changed: " + entry.getKey().getFileName());
            try (var paths = Files.walk(directory)) {
                Set<Path> expected = new HashSet<>(files.keySet());
                expected.add(directory.resolve(".editor.lock"));
                require(new HashSet<>(paths.filter(Files::isRegularFile).toList()).equals(expected), "Saved project file set changed");
            }
        }
        @Override public void close() throws IOException { store.close(); }
    }
    private static JsonElement observe(RuntimeItemTemplates.Template template) {
        ItemStack stack = template.get();
        try { return encodeItem(stack); } finally { if (stack != ItemStack.EMPTY) stack.invalidateCaps(); }
    }
    private static JsonElement normalizedItem(JsonElement expected) {
        var result = RuntimeItemStackCodec.CODEC.parse(JsonOps.INSTANCE, expected);
        require(result.error().isEmpty() && result.result().isPresent(), "Expected runtime item does not decode");
        ItemStack stack = result.result().orElseThrow();
        try { return encodeItem(stack); } finally { if (stack != ItemStack.EMPTY) stack.invalidateCaps(); }
    }
    private static JsonElement encodeItem(ItemStack stack) {
        var result = RuntimeItemStackCodec.CODEC.encodeStart(JsonOps.INSTANCE, stack);
        require(result.error().isEmpty() && result.result().isPresent(), "Native item does not encode");
        return result.result().orElseThrow();
    }
    private static void point(SpawnPointData actual, JsonObject expected, WorldBinding binding) {
        JsonArray p = expected.getAsJsonArray("Position");
        require(actual != null && actual.getDimension().location().toString().equals(binding.dimensions().get(id(expected.get("Dimension").getAsString())).toString())
                && actual.getX() == p.get(0).getAsDouble() && actual.getY() == p.get(1).getAsDouble() && actual.getZ() == p.get(2).getAsDouble()
                && actual.getYaw() == expected.get("Yaw").getAsFloat() && actual.getPitch() == expected.get("Pitch").getAsFloat(), "Mapped ordered point differs");
    }
    private static void area(AreaData actual, JsonObject expected) {
        JsonArray a = expected.getAsJsonArray("Position1"), b = expected.getAsJsonArray("Position2");
        require(actual.pos1().getX() == a.get(0).getAsInt() && actual.pos1().getY() == a.get(1).getAsInt() && actual.pos1().getZ() == a.get(2).getAsInt()
                && actual.pos2().getX() == b.get(0).getAsInt() && actual.pos2().getY() == b.get(1).getAsInt() && actual.pos2().getZ() == b.get(2).getAsInt(), "Ordered area corners differ");
    }
    private static void guard(FPSMCore core, CSDeathMatchMap template, WorldBinding binding, java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path directory) throws IOException {
        require(core != null && core.isActive() && core.getServer().isSameThread() && FPSMCore.getInstance() == core
                && template.getServerLevel().getServer() == core.getServer(), "Exact active owner server required");
        Path root = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
        Path suppliedGame = FMLLoader.getGamePath();
        for (Path part : suppliedGame) require(!part.toString().equals(".."), "Parent traversal refused");
        Path game = suppliedGame.toAbsolutePath().normalize();
        require(game.isAbsolute() && game.equals(game.normalize()) && game.startsWith(root)
                && game.getNameCount() == root.getNameCount() + 2 && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-q76-q78-q79-") && game.equals(game.toRealPath()), "Canonical isolated Q79 game required");
        require(directory != null && directory.isAbsolute() && directory.equals(directory.normalize())
                && directory.getParent().equals(game.getParent()) && directory.getParent().toRealPath().equals(directory.getParent())
                && !Files.exists(directory, LinkOption.NOFOLLOW_LINKS) && binding != null && freshCheck != null, "Fresh canonical sibling and actual binding/check required");
    }
    private static final class Baseline {
        final Map<String, List<BaseMap>> lists = new LinkedHashMap<>();
        final Map<String, List<BaseMap>> contents = new LinkedHashMap<>();
        final Map<String, PlayerTeam> scoreboard = new LinkedHashMap<>();
        final Map<String, Set<String>> members = new LinkedHashMap<>();
        final Map<CapabilityMap<?, ?>, List<? extends FPSMCapability<?>>> capabilities = new IdentityHashMap<>();
        final Map<BaseMap, List<ServerTeam>> rosters = new IdentityHashMap<>();
        final JsonElement templateConfiguration;
        final AreaData templateArea;
        final String templateName;
        Baseline(FPSMCore core, CSDeathMatchMap template) {
            core.getAllMaps().forEach((key, maps) -> { lists.put(key, maps); contents.put(key, List.copyOf(maps)); });
            core.getServer().getScoreboard().getPlayerTeams().forEach(team -> {
                scoreboard.put(team.getName(), team); members.put(team.getName(), Set.copyOf(team.getPlayers()));
            });
            for (List<BaseMap> maps : contents.values()) for (BaseMap map : maps) capture(map);
            if (!rosters.containsKey(template)) capture(template);
            templateConfiguration = template.configToJson().deepCopy();
            templateArea = template.getMapArea(); templateName = template.getMapName();
        }
        void capture(BaseMap map) {
            capabilities.put(map.getCapabilityMap(), List.copyOf(map.getCapabilityMap().values()));
            List<ServerTeam> roster = List.copyOf(map.getMapTeams().getTeamsWithSpectator()); rosters.put(map, roster);
            for (ServerTeam team : roster) capabilities.put(team.getCapabilityMap(), List.copyOf(team.getCapabilityMap().values()));
        }
        void verify(FPSMCore core, CSDeathMatchMap template) {
            verify(core, template, List.of());
        }
        void verify(FPSMCore core, CSDeathMatchMap template, List<PlayerTeam> additional) {
            require(lists.keySet().equals(core.getAllMaps().keySet()), "Original GAMES types changed");
            lists.forEach((type, maps) -> {
                require(core.getAllMaps().get(type) == maps && maps.size() == contents.get(type).size(), "Original GAMES list changed");
                for (int i = 0; i < maps.size(); i++) require(maps.get(i) == contents.get(type).get(i), "Original map identity/order changed");
            });
            Set<String> expectedNames = new HashSet<>(scoreboard.keySet());
            for (var team : additional) require(expectedNames.add(team.getName())
                    && core.getServer().getScoreboard().getPlayerTeam(team.getName()) == team && team.getPlayers().isEmpty(), "Unexpected retained scoreboard team");
            require(new HashSet<>(core.getServer().getScoreboard().getTeamNames()).equals(expectedNames), "Scoreboard team names changed");
            scoreboard.forEach((name, team) -> require(core.getServer().getScoreboard().getPlayerTeam(name) == team
                    && Set.copyOf(team.getPlayers()).equals(members.get(name)), "Original scoreboard identity/members changed"));
            rosters.forEach((map, roster) -> {
                require(map.getMapTeams().getTeamsWithSpectator().size() == roster.size(), "Original team roster changed");
                for (ServerTeam team : roster) require(map.getMapTeams().getTeamsWithSpectator().stream().anyMatch(item -> item == team), "Original team identity changed");
                require(capabilities.containsKey(map.getCapabilityMap()), "Original map container changed");
                for (ServerTeam team : roster) require(capabilities.containsKey(team.getCapabilityMap()), "Original team container changed");
            });
            capabilities.forEach((container, expected) -> {
                require(!container.isClosed(), "Original capability container closed");
                var actual = container.values();
                require(actual.size() == expected.size(), "Original capabilities changed");
                for (FPSMCapability<?> value : expected) require(actual.stream().anyMatch(item -> item == value), "Original capability identity changed");
            });
            require(template.configToJson().equals(templateConfiguration) && template.getMapArea() == templateArea
                    && template.getMapName().equals(templateName), "Template configuration/area/name changed");
        }
    }

    private static EditorId id(String value) { return EditorId.parse(value); }
    private static JsonObject json(byte[] value) { return ExactJson.parse(new String(value, StandardCharsets.UTF_8)).toJson().getAsJsonObject(); }
    private static String freshName() { return "q79_dm_" + UUID.randomUUID().toString().replace("-", ""); }
    private static Throwable caught(Runnable action) {
        try { action.run(); } catch (RuntimeException | Error failure) { return failure; }
        throw new IllegalStateException("Expected refusal");
    }
    @FunctionalInterface private interface CheckedAction { void run() throws IOException; }
    private static Throwable caughtChecked(CheckedAction action) {
        try { action.run(); } catch (IOException | RuntimeException | Error failure) { return failure; }
        throw new IllegalStateException("Expected refusal");
    }
    private static void expectLease(String reason, CheckedAction action) {
        Throwable failure = caughtChecked(action);
        require(failure instanceof RuntimeMapLeaseException && failure.getMessage().equals("editor:runtime_map/" + reason), "Wrong lease refusal: " + failure);
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
