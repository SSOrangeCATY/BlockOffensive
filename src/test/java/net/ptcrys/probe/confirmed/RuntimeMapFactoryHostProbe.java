package net.ptcrys.probe.confirmed;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraft.world.scores.PlayerTeam;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.RuntimeMapLease;
import net.ptcrys.fpsmatch.core.RuntimeMapLeaseException;
import net.ptcrys.fpsmatch.core.capability.CapabilityMap;
import net.ptcrys.fpsmatch.core.capability.FPSMCapability;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.map.MapConstructionScope;
import net.ptcrys.fpsmatch.core.map.MapInitialConfiguration;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapBuild;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactories;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactory;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.MinecraftRuntimeInstallations;
import net.ptcrys.fpsmatch.editor.common.backend.windows.WindowsFileIdentityProvider;
import net.ptcrys.fpsmatch.editor.core.installation.InstallationBundle;
import net.ptcrys.fpsmatch.editor.core.installation.InstallationPlan;
import net.ptcrys.fpsmatch.editor.core.installation.LocalInstallationIndex;
import net.ptcrys.fpsmatch.editor.core.worldio.FileIdentityProvider;
import net.ptcrys.fpsmatch.editor.core.worldio.FileIdentityProviders;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceContentValidators;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducers;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.LoadedProject;
import net.ptcrys.fpsmatch.editor.core.session.PreparedRuntime;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeAdapter;
import net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeAdapters;
import net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeInput;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectStorageException;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.DocumentType;
import net.ptcrys.fpsmatch.editor.core.types.DocumentTypes;
import net.ptcrys.fpsmatch.editor.core.worldaccess.WorldBinding;
import net.ptcrys.fpsmatch.editor.core.worldaccess.WorldBindingCheckResult;

/** Q79 generic seam on a real owner server; no BO item/complete-content acceptance. */
final class RuntimeMapFactoryHostProbe {
    private static final EditorId OWNER = EditorId.parse("probeq79:owner");
    private static final EditorId OTHER = EditorId.parse("probeq79:other");
    private static final EditorId TYPE = EditorId.parse("probeq79:string");
    private static final EditorId ADAPTER = EditorId.parse("probeq79:adapter");
    private static final EditorId FACTORY = EditorId.parse("probeq79:factory");
    private static final EditorId MAIN = EditorId.parse("project:main");
    private static final UUID DOCUMENT = new UUID(0x5137390000000000L, 1);
    private static State failedInstallationForStop;
    private RuntimeMapFactoryHostProbe() { }

    static JsonObject run(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
                          WorldBindingCheckResult check, java.util.function.Supplier<WorldBindingCheckResult> freshCheck, Path projectDirectory) throws IOException {
        require(core != null && core.isActive() && core.getServer().isSameThread()
                && FPSMCore.getInstance() == core && template.getServerLevel().getServer() == core.getServer(),
                "Factory probe requires the exact active server owner");
        Path root = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
        Path suppliedGame = FMLLoader.getGamePath();
        for (Path part : suppliedGame) require(!part.toString().equals(".."), "Parent traversal refused");
        Path game = suppliedGame.toAbsolutePath().normalize();
        require(game.startsWith(root) && game.getNameCount() == root.getNameCount() + 2
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-q76-q78-q79-")
                && game.equals(game.toRealPath()), "Factory probe requires a canonical isolated Q79 game");
        require(projectDirectory != null && projectDirectory.isAbsolute()
                && projectDirectory.equals(projectDirectory.normalize())
                && projectDirectory.getParent().equals(game.getParent())
                && projectDirectory.getParent().toRealPath().equals(projectDirectory.getParent())
                && !Files.exists(projectDirectory, LinkOption.NOFOLLOW_LINKS), "Factory project must be a fresh canonical sibling of isolated game");
        require(binding != null && check != null, "Actual confirmed binding/check required");
        Files.createDirectory(projectDirectory);
        require(projectDirectory.toRealPath().equals(projectDirectory), "Created factory project directory is not canonical");
        Baseline baseline = new Baseline(core, template);
        JsonArray cases = new JsonArray();

        for (String variant : List.of("wrong-owner", "wrong-class", "missing-adapter", "duplicate")) {
            State state = new State(core, template, "normal");
            ExtensionRegistry registry = registry(state, variant);
            boolean unavailable = variant.equals("missing-adapter") || variant.equals("duplicate");
            require(registry.find(NativeMapFactories.KIND, FACTORY).isEmpty() == unavailable,
                    "Frozen registry availability differs for " + variant);
            try (Fixture fixture = fixture(projectDirectory.resolve(variant), registry)) {
                String reason = variant.equals("missing-adapter") || variant.equals("duplicate")
                        ? "unavailable" : "invalid_registration";
                diagnostic(reason, () -> construct(registry, fixture.prepared, core, binding, check, freshName(), () -> false));
                require(state.dimensions == 0 && state.constructors == 0, "Registration rejection reached extension callback");
                fixture.unchanged();
                cases.add(record(variant, "saved String preparation; exact typed refusal before dimensions/constructor; source unchanged"));
            }
            baseline.verify(core, template);
        }
        State front = new State(core, template, "normal");
        ExtensionRegistry registry = registry(front, "normal");
        try (Fixture fixture = fixture(projectDirectory.resolve("front-doors"), registry)) {
            ExtensionRegistry distinct = registry(new State(core, template, "normal"), "normal");
            require(fixture.prepared.preparedWith(registry) && !fixture.prepared.preparedWith(distinct)
                    && !fixture.prepared.preparedWith(null), "Preparation registry identity gate differs");
            diagnostic("preparation_mismatch", () -> construct(distinct, fixture.prepared, core, binding, check, freshName(), () -> false));
            for (String name : new String[] {null, "", " ", "a/b", "a\\b", "a\0b", "x".repeat(129)})
                diagnostic("invalid_input", () -> construct(registry, fixture.prepared, core, binding, check, name, () -> false));
            AtomicReference<Throwable> offThread = new AtomicReference<>();
            Thread worker = new Thread(() -> offThread.set(caught(() -> construct(registry, fixture.prepared,
                    core, binding, check, freshName(), () -> { throw new AssertionError("Wrong thread reached callback"); }))), "q79-factory-wrong-thread");
            worker.setDaemon(true);
            worker.start();
            try { worker.join(5000); }
            catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
            require(!worker.isAlive(), "Wrong-thread gate did not complete within five seconds");
            diagnostic("wrong_thread", () -> raise(offThread.get()));
            diagnostic("cancelled", () -> construct(registry, fixture.prepared, core, binding, check, freshName(), () -> true));
            for (Throwable failure : List.of(new IllegalArgumentException("q79 early supplier"), new AssertionError("q79 early supplier")))
                same(failure, () -> construct(registry, fixture.prepared, core, binding, check, freshName(), () -> { raise(failure); return false; }));
            require(front.dimensions == 0 && front.constructors == 0, "Front-door failure reached native callback");
            fixture.unchanged();
            cases.add(record("front-doors", "distinct registry; seven invalid names; bounded wrong thread; early cancellation/RuntimeException/Error; zero dimensions/constructor callbacks"));
        }
        baseline.verify(core, template);
        for (String mode : List.of("success", "constructor-runtime", "constructor-error", "null-result", "wrong-name",
                "early-games", "verify-closes-map", "verify-runtime", "verify-error", "verify-with-cleanup-failure",
                "late-cancel", "late-supplier-runtime", "late-supplier-error", "adopt-busy",
                "retirement-busy-runtime", "retirement-busy-error")) {
            State state = new State(core, template, mode);
            ExtensionRegistry selected = registry(state, "normal");
            try (Fixture fixture = fixture(projectDirectory.resolve(mode), selected)) {
                WorldBindingCheckResult currentCheck = freshCheck.get();
                BooleanSupplier cancellation = () -> {
                    require(!state.verified, "Cancellation callback ran after domain verification");
                    if (state.map != null && mode.equals("late-cancel")) return true;
                    if (state.map != null && mode.startsWith("late-supplier")) raise(state.primary);
                    return false;
                };
                try {
                if (mode.equals("success") || mode.startsWith("retirement-busy-")) {
                    NativeMapFactories.Candidate candidate = construct(selected, fixture.prepared, core, binding, currentCheck, freshName(), cancellation);
                    RuntimeMapLease lease = candidate.lease();
                    try {
                        require(candidate.map() == state.map && candidate.preparation() == fixture.prepared,
                                "Candidate lost exact map/preparation identity");
                        require(candidate.lease() == lease, "Candidate lease identity changed across observations");
                        lease.requireOpen();
                        require(state.map.hasRuntimeOwnership() && state.releases == 0 && state.verified,
                                "Candidate not permanently adopted, or released too early");
                        require(!published(core, state.map), "Successful candidate was published into GAMES");
                        expectLease("owned_definition", state.map::requireLegacyPersistence);
                        if (mode.startsWith("retirement-busy-")) {
                            state.retirementBusy = true;
                            same(state.primary, candidate::close);
                            require(candidate.map() == state.map && candidate.preparation() == fixture.prepared
                                    && candidate.lease() == lease, "Readiness refusal changed candidate observations");
                            lease.requireOpen();
                            state.assertConsumersOpen();
                            require(state.releases == 0 && state.map.hasRuntimeOwnership()
                                    && !published(core, state.map), "Readiness refusal released, unclaimed or published candidate");
                            fixture.unchanged();
                            state.readinessRefusalObserved = true;
                            state.retirementBusy = false;
                        }
                    } finally {
                        state.retirementBusy = false;
                        candidate.close();
                    }
                    candidate.close();
                    expectLease("closed", candidate::map);
                    expectLease("closed", candidate::preparation);
                    expectLease("closed", candidate::lease);
                    expectLease("closed", lease::requireOpen);
                    require(state.map.hasRuntimeOwnership(), "Close erased permanent ownership");
                    expectLease("owned_definition", state.map::requireLegacyPersistence);
                } else {
                    Throwable failure;
                    try { failure = caught(() -> construct(selected, fixture.prepared, core, binding, currentCheck, freshName(), cancellation)); }
                    finally { if (state.legacy != null) state.legacy.close(); }
                    if (mode.equals("adopt-busy")) {
                        expectLease("busy", () -> raise(failure));
                        require(!state.map.hasRuntimeOwnership(), "Failed adoption permanently claimed map");
                    } else if (mode.contains("runtime") || mode.contains("error") || mode.equals("verify-with-cleanup-failure")) {
                        require(failure == state.primary, "Primary callback exception identity replaced in " + mode);
                        if (mode.equals("verify-with-cleanup-failure"))
                            require(Arrays.stream(failure.getSuppressed()).anyMatch(item -> item == state.cleanupFailure), "Cleanup exception not suppressed on exact original");
                    } else diagnostic(mode.equals("late-cancel") ? "cancelled" : "invalid_result", () -> raise(failure));
                }
                } finally {
                    // Remove only this diagnostic's forbidden publication, even on a failed assertion.
                    // Consumer/scoreboard cleanup is exclusively production scope/lease work.
                    if (mode.equals("early-games") && state.publishedList != null) state.removeOwnPublication();
                }
                require(state.dimensions == 1 && state.constructors == 1, "Native callback count differs in " + mode);
                state.assertReleased();
                fixture.unchanged();
                baseline.verify(core, template);
                JsonObject entry = record(mode, "exact candidate consumers closed; exact candidate scoreboard teams removed before one shared release; saved source and original graph unchanged");
                entry.addProperty("releaseCount", state.releases);
                entry.addProperty("consumerClosureObservedBeforeRelease", state.consumerClosureObserved);
                entry.addProperty("scoreboardRemovalObservedBeforeRelease", state.scoreboardRemovalObserved);
                entry.addProperty("domainVerifyRan", state.verified);
                if (mode.equals("success")) entry.addProperty("exactMapPreparationLeaseAndPermanentOwnershipObserved", true);
                if (mode.startsWith("retirement-busy-")) {
                    entry.addProperty("readinessExactFailureLeftCandidateLeaseConsumersAndScoreboardOpen", state.readinessRefusalObserved);
                    entry.addProperty("retryAfterReadinessClearedRetiredExactlyOnce", true);
                }
                if (mode.equals("adopt-busy")) entry.addProperty("openLegacyScopePreventedClaimAndAfterConsumersStillRan", true);
                cases.add(entry);
            }
        }
        JsonObject report = new JsonObject();
        report.addProperty("status", "PASS");
        report.addProperty("scope", "Q79 third-party String factory contract on actual confirmed server; no BO full content, installation, restart or gameplay acceptance");
        report.addProperty("unconstructedCounterexample", "Public final mapName cannot be renamed through public configured-map APIs; verifier closes exact map capability to exercise post-verifier host recheck instead");
        report.add("cases", cases);
        return report;
    }

    private static NativeMapFactories.Candidate construct(ExtensionRegistry registry, PreparedRuntime<?> prepared,
            FPSMCore core, WorldBinding binding, WorldBindingCheckResult check, String name, BooleanSupplier cancelled) {
        return NativeMapFactories.construct(registry, FACTORY, prepared, core, binding, check, name, cancelled);
    }

    /** Q80 first-install checks; the final intentional failure leaves the global recovery guard closed. */
    static JsonObject runInstallations(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            Supplier<WorldBindingCheckResult> freshCheck, Path freshDirectory) throws IOException {
        require(core != null && core.isActive() && core.getServer().isSameThread()
                && FPSMCore.getInstance() == core && template.getServerLevel().getServer() == core.getServer(),
                "Installation probe requires the exact active server owner");
        Path isolationRoot = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
        Path game = FMLLoader.getGamePath().toAbsolutePath().normalize();
        require(game.startsWith(isolationRoot) && game.getNameCount() == isolationRoot.getNameCount() + 2
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-q76-q78-q79-")
                && game.equals(game.toRealPath()), "Installation probe requires a canonical isolated game");
        require(freshDirectory != null && freshDirectory.isAbsolute() && freshDirectory.equals(freshDirectory.normalize())
                && freshDirectory.getParent().equals(game.getParent())
                && freshDirectory.getParent().equals(freshDirectory.getParent().toRealPath())
                && !Files.exists(freshDirectory, LinkOption.NOFOLLOW_LINKS), "Installation scratch must be a fresh isolated game sibling");
        require(binding != null && freshCheck != null && core.checkGameType(CSDeathMatchMap.TYPE),
                "Actual registered target and binding required");
        Files.createDirectory(freshDirectory);
        FileIdentityProvider identities = System.getProperty("os.name").startsWith("Windows")
                ? new WindowsFileIdentityProvider() : FileIdentityProviders.jdk();
        Baseline baseline = new Baseline(core, template);
        Map<InstallationPlan.Key, LocalInstallationIndex.Record> originalRecords = Map.copyOf(core.runtimeInstallations().records());
        Map<String, String> originalLegacy = legacyFiles(core);
        JsonArray cases = new JsonArray();
        Path replacementMarker = game.getParent().resolve("q81-replacement-busy.txt");
        if (Files.exists(replacementMarker, LinkOption.NOFOLLOW_LINKS)) {
            String markerText = Files.readString(replacementMarker);
            String fault = markerText.strip();
            require(markerText.equals(fault + "\n"), "Fault marker must be one exact line");
            require(Set.of("Q81_REPLACEMENT_BUSY_V1", "Q81_REPLACEMENT_CANCEL_V1",
                    "Q81_REPLACEMENT_CLEANUP_V1").contains(fault), "Wrong replacement fault marker");
            return runReplacementBusy(core, template, binding, freshCheck, freshDirectory, identities, baseline,
                    originalRecords, originalLegacy, fault);
        }
        int physicalChecksUsed = 0;

        State outer = new State(core, template, "installation-legacy");
        State inner = new State(core, template, "normal");
        ExtensionRegistry outerRegistry = registry(outer, "normal"), innerRegistry = registry(inner, "normal");
        try (Fixture outerSource = fixture(freshDirectory.resolve("outer-source"), outerRegistry);
             Fixture innerSource = fixture(freshDirectory.resolve("inner-source"), innerRegistry);
             InstallationBundle<String> outerBundle = InstallationBundle.capture(outerSource.access, outerSource.prepared,
                     outerRegistry, freshDirectory.resolve("outer.zip"), freshDirectory.resolve("outer-verification"), identities, () -> false);
             InstallationBundle<String> innerBundle = InstallationBundle.capture(innerSource.access, innerSource.prepared,
                     innerRegistry, freshDirectory.resolve("inner.zip"), freshDirectory.resolve("inner-verification"), identities, () -> false)) {
            InstallationPlan outerPlan = installationPlan(outerBundle, binding), innerPlan = installationPlan(innerBundle, binding);
            WorldBindingCheckResult check = freshCheck.get();
            physicalChecksUsed++;
            AtomicBoolean nestedAttempted = new AtomicBoolean();
            BooleanSupplier cancelled = () -> {
                if (nestedAttempted.compareAndSet(false, true)) {
                    require(outer.dimensions == 0 && outer.constructors == 0, "Nested test was not the first supplier callback");
                    expectLease("busy", () -> {
                        try { core.runtimeInstallations().install(core, innerRegistry, innerBundle, innerPlan, binding, check,
                                UUID.randomUUID(), () -> false); }
                        catch (IOException failure) { throw new UncheckedIOException(failure); }
                    });
                    require(inner.dimensions == 0 && inner.constructors == 0, "Nested installation reached extension callbacks");
                }
                return false;
            };
            NativeMapFactories.Candidate installed = core.runtimeInstallations().install(core, outerRegistry, outerBundle,
                    outerPlan, binding, check, UUID.randomUUID(), cancelled);
            try {
                require(nestedAttempted.get() && inner.dimensions == 0 && inner.constructors == 0,
                        "Nested different-key installation was not refused without construction");
                require(outer.installationPersistenceObserved && installed.map() == outer.map && published(core, outer.map),
                        "Successful install did not exercise pre-adoption persistence gates or publication");
                require(core.runtimeInstallations().records().get(outerPlan.key()).state() == LocalInstallationIndex.State.ACTIVE,
                        "Installed record did not reach ACTIVE");
                require(core.getLegacyMapsByClass(BaseMap.class).stream().noneMatch(map -> map == outer.map),
                        "Dedicated installed identity leaked into old bulk-save selection");
                outerSource.unchanged(); innerSource.unchanged();
            } finally { installed.close(); }
            outer.assertReleased();
            require(!published(core, outer.map), "Closing installed candidate retained GAMES visibility");
            cases.add(record("nested-install-and-pre-adoption-legacy-writes",
                    "first supplier nested a different key: BUSY and zero inner callbacks; saveConfig/saveData/saveDataAtomic/openLegacyPersistence refused before ownership; no legacy bytes changed; real ACTIVE publication and retirement"));
        }
        baseline.verify(core, template);

        State drift = new State(core, template, "installation-drift");
        ExtensionRegistry driftRegistry = registry(drift, "normal");
        try (Fixture source = fixture(freshDirectory.resolve("drift-source"), driftRegistry);
             InstallationBundle<String> bundle = InstallationBundle.capture(source.access, source.prepared, driftRegistry,
                     freshDirectory.resolve("drift.zip"), freshDirectory.resolve("drift-verification"), identities, () -> false)) {
            InstallationPlan plan = installationPlan(bundle, binding);
            WorldBindingCheckResult driftCheck = freshCheck.get();
            physicalChecksUsed++;
            NativeMapFactories.Candidate candidate = core.runtimeInstallations().install(core, driftRegistry, bundle, plan,
                    binding, driftCheck, UUID.randomUUID(), () -> false);
            try {
                require(drift.ownedTypeReads == 2, "Publication reread an extensible type after its final authentication");
                require(core.getAllMaps().getOrDefault(plan.key().type(), List.of()).stream().anyMatch(map -> map == drift.map),
                        "Installed map was not published under the fixed plan key");
                require(!drift.map.getGameType().equals(plan.key().type()), "Adversarial next type observation did not drift");
                require(core.getAllMaps().values().stream().flatMap(List::stream).filter(map -> map == drift.map).count() == 1,
                        "Drifting getter duplicated or displaced the installed identity");
                require(core.runtimeInstallations().records().get(plan.key()).state() == LocalInstallationIndex.State.ACTIVE,
                        "Fixed-key publication did not reach ACTIVE");
                source.unchanged();
            } finally { candidate.close(); }
            drift.assertReleased();
            require(!published(core, drift.map), "Retirement failed to withdraw the drifting map by identity");
            cases.add(record("fixed-publication-key-after-extensible-type-check",
                    "real BaseMap override returns exact type for both owned authentication reads and a different type on the next read; GAMES uses fixed plan type and retires by exact identity"));
        }
        baseline.verify(core, template);
        require(originalLegacy.equals(legacyFiles(core)), "Installation checks changed old persistence bytes");
        originalRecords.forEach((key, value) -> require(value.equals(core.runtimeInstallations().records().get(key)),
                "Installation probe changed a preexisting ownership record"));

        // Last: the live head change is deliberate retained recovery evidence, not repaired by this probe.
        require(failedInstallationForStop == null, "A failed installation already awaits actual core-stop verification");
        State failing = new State(core, template, "installation-publication-failure");
        failing.retirementBusy = true;
        ExtensionRegistry failureRegistry = registry(failing, "normal");
        try (Fixture source = fixture(freshDirectory.resolve("failure-source"), failureRegistry);
             InstallationBundle<String> bundle = InstallationBundle.capture(source.access, source.prepared, failureRegistry,
                     freshDirectory.resolve("failure.zip"), freshDirectory.resolve("failure-verification"), identities, () -> false)) {
            InstallationPlan plan = installationPlan(bundle, binding);
            WorldBindingCheckResult failureCheck = freshCheck.get();
            physicalChecksUsed++;
            Throwable failure = caught(() -> {
                try { core.runtimeInstallations().install(core, failureRegistry, bundle, plan, binding, failureCheck,
                        UUID.randomUUID(), () -> false); }
                catch (IOException checked) { throw new UncheckedIOException(checked); }
            });
            Throwable original = failure instanceof UncheckedIOException wrapped ? wrapped.getCause() : failure;
            require(original instanceof ProjectStorageException storage && storage.code() == ProjectStorageException.Code.CONFLICT,
                    "Publication-time CURRENT change did not preserve its storage CONFLICT");
            require(failing.publicationHeadChanged && failing.ownedTypeReads == 2,
                    "Head change was not injected in the final publication type authentication");
            require(Arrays.stream(original.getSuppressed()).anyMatch(item -> item == failing.installationBusyFailure),
                    "The exact readiness BUSY was not retained on original failure");
            require(!published(core, failing.map), "Failed installation left a visible runtime map");
            failing.assertConsumersOpen();
            require(failing.releases == 0 && failing.map.hasRuntimeOwnership(), "Readiness refusal retired or unclaimed the failed installation");
            require(failing.withdrawalObservedBeforeReadiness, "Readiness callback ran before failed publication withdrawal");
            require(core.runtimeInstallations().status() == MinecraftRuntimeInstallations.Status.RECOVERY_REQUIRED,
                    "Persistent failure did not close the global recovery guard");
            expectLease("recovery_required", () -> core.runtimeInstallations().requireLegacyConstruction(CSDeathMatchMap.TYPE, freshName()));
            require(core.runtimeInstallations().lookupRequest(UUID.randomUUID()).status() == LocalProjectStore.RequestStatus.UNKNOWN,
                    "Protected controller UNKNOWN query reported success");
            require(core.runtimeInstallations().status() == MinecraftRuntimeInstallations.Status.RECOVERY_REQUIRED,
                    "UNKNOWN query cleared controller protection");
            try {
                core.runtimeInstallations().reopenBundle(plan.key(), failureRegistry, String.class,
                        freshDirectory.resolve("forbidden-reopen.zip"), freshDirectory.resolve("forbidden-reopen"), () -> false);
                throw new IllegalStateException("Protected controller reopened installation");
            } catch (RuntimeMapLeaseException refusal) {
                require(refusal.getMessage().equals("editor:runtime_map/recovery_required"), "Wrong protected reopen refusal");
            }
            require(!Files.exists(freshDirectory.resolve("forbidden-reopen.zip")), "Protected reopen wrote scratch");
            source.unchanged();
            baseline.verify(core, template, failing.teams.stream().map(ServerTeam::getPlayerTeam).toList());
            require(originalLegacy.equals(legacyFiles(core)), "Persistent failure changed old persistence bytes");
            failing.readinessRefusalObserved = true;
            failing.retirementBusy = false;
            failedInstallationForStop = failing;
            cases.add(record("published-failure-with-busy-retirement",
                    "final publication authentication changes CURRENT bytes without changing its valid JSON records; original transition CONFLICT retains BUSY cleanup failure, GAMES identity withdrawn while exact consumers remain OPEN; global recovery guard closed; readiness cleared for actual core-stop retry"));
        }
        JsonObject report = new JsonObject();
        report.addProperty("status", "PASS");
        report.addProperty("scope", "Q80 actual first-install generic host checks; final global recovery guard intentionally remains closed; failed OPEN consumers await actual core-stop retry");
        report.addProperty("physicalChecksUsed", physicalChecksUsed);
        report.addProperty("coreStopRetryPending", true);
        report.add("cases", cases);
        return report;
    }

    private static JsonObject runReplacementBusy(FPSMCore core, CSDeathMatchMap template, WorldBinding binding,
            Supplier<WorldBindingCheckResult> freshCheck, Path directory, FileIdentityProvider identities, Baseline baseline,
            Map<InstallationPlan.Key, LocalInstallationIndex.Record> originalRecords, Map<String, String> originalLegacy, String fault) throws IOException {
        require(failedInstallationForStop == null, "Existing failed installation pending");
        boolean busy = fault.equals("Q81_REPLACEMENT_BUSY_V1");
        boolean cancel = fault.equals("Q81_REPLACEMENT_CANCEL_V1");
        State oldState = new State(core, template, busy ? "replacement-retirement-busy" :
                cancel ? "replacement-post-cas-cancel" : "replacement-retirement-cleanup");
        State newState = new State(core, template, "normal");
        ExtensionRegistry oldRegistry = registry(oldState, "normal"), newRegistry = registry(newState, "normal");
        try (Fixture oldSource = fixture(directory.resolve("replacement-source-a"), oldRegistry);
             Fixture newSource = fixture(directory.resolve("replacement-source-b"), newRegistry);
             InstallationBundle<String> oldBundle = InstallationBundle.capture(oldSource.access, oldSource.prepared, oldRegistry,
                     directory.resolve("replacement-a.zip"), directory.resolve("replacement-check-a"), identities, () -> false);
             InstallationBundle<String> newBundle = InstallationBundle.capture(newSource.access, newSource.prepared, newRegistry,
                     directory.resolve("replacement-b.zip"), directory.resolve("replacement-check-b"), identities, () -> false)) {
            InstallationPlan oldPlan = installationPlan(oldBundle, binding);
            InstallationPlan newPlan = newBundle.plan(UUID.randomUUID(), oldPlan.key(), FACTORY, "1.20.1", binding.dimensions());
            UUID oldRequest = UUID.randomUUID();
            NativeMapFactories.Candidate old = core.runtimeInstallations().install(core, oldRegistry, oldBundle, oldPlan,
                    binding, freshCheck.get(), oldRequest, () -> false);
            var beforeState = core.runtimeInstallations().lookupRequest(
                    core.runtimeInstallations().lookupRequest(oldRequest).currentCommitId()).saved().state();
            RuntimeMapLease oldLease = old.lease();
            LocalInstallationIndex.Record oldRecord = core.runtimeInstallations().records().get(oldPlan.key());
            var installed = core.runtimeInstallations().captureInstalled(oldRecord);
            WorldBindingCheckResult check = freshCheck.get();
            replacementPreflight(core, newRegistry, newBundle, newPlan, installed, oldState, newState, binding, check);
            oldState.retirementBusy = busy;
            UUID requestId = UUID.randomUUID();
            Throwable failure = caught(() -> {
                try { core.runtimeInstallations().replace(core, newRegistry, newBundle, newPlan, installed,
                        binding, check, requestId, () -> cancel && oldState.releases == 1); }
                catch (IOException checked) { throw new UncheckedIOException(checked); }
            });
            if (busy) require(failure == oldState.installationBusyFailure, "Replacement lost exact retirement BUSY");
            else if (cancel) require(failure instanceof DocumentCodecException codec && codec.problems().stream()
                    .anyMatch(problem -> problem.code().toString().equals("editor:native_map/cancelled")),
                    "Post-CAS cancellation did not retain typed cancellation");
            else require(failure == oldState.cleanupFailure, "Replacement lost exact terminal cleanup exception");
            require(newState.dimensions == 1 && newState.constructors == 0 && newState.map == null,
                    "New factory constructed before old retirement completed");
            require(oldState.readinessCalls == 1 && oldState.withdrawalObservedBeforeReadiness
                    && oldState.replacementConstructionBusyObserved, "Old readiness was repeated, visible or allowed construction");
            require(!published(core, oldState.map), "Replacement BUSY retained old visibility");
            if (busy) {
                oldLease.requireOpen();
                oldState.assertConsumersOpen();
                require(oldState.releases == 0, "BUSY retired old consumers");
            } else {
                expectLease("closed", oldLease::requireOpen);
                oldState.assertReleased();
                old.close(); oldLease.close();
                require(oldState.releases == 1 && oldState.readinessCalls == 1,
                        "Terminal replacement cleanup was repeated");
            }
            require(core.runtimeInstallations().status() == MinecraftRuntimeInstallations.Status.RECOVERY_REQUIRED,
                    "Replacement BUSY failed to protect controller");
            expectLease("recovery_required", () -> core.runtimeInstallations().requireLegacyConstruction(oldPlan.key().type(), oldPlan.key().name()));
            var receipt = core.runtimeInstallations().lookupRequest(requestId);
            require(receipt.status() == LocalProjectStore.RequestStatus.PUBLISHED, "Replacement PREPARED receipt absent");
            var current = core.runtimeInstallations().lookupRequest(receipt.currentCommitId());
            require(current.status() == LocalProjectStore.RequestStatus.PUBLISHED, "Recovery protection receipt absent");
            var state = current.saved().state();
            require(state.assets().get(oldPlan.installationId()).content().equals(oldBundle.bytes())
                    && state.assets().get(newPlan.installationId()).content().equals(newBundle.bytes()),
                    "Replacement recovery lost exact archive assets");
            Path indexDirectory = core.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve(".editor-platform/installations");
            require(Arrays.equals(Files.readAllBytes(directory.resolve("replacement-a.zip")),
                            Files.readAllBytes(indexDirectory.resolve("assets/" + oldBundle.bytes().sha256() + ".blob")))
                    && Arrays.equals(Files.readAllBytes(directory.resolve("replacement-b.zip")),
                            Files.readAllBytes(indexDirectory.resolve("assets/" + newBundle.bytes().sha256() + ".blob"))),
                    "Replacement recovery archive bytes differ");
            var document = state.documents().get(newPlan.installationId());
            require(document != null && document.assetDependencies().equals(Set.of(oldPlan.installationId(), newPlan.installationId())),
                    "Replacement recovery document lost one retained input");
            try (var input = new java.io.DataInputStream(Files.newInputStream(indexDirectory.resolve("documents/" + document.content().sha256() + ".blob")))) {
                require(input.readInt() == 0x45444931 && input.readInt() == 2
                        && input.readUTF().equals("RECOVERY_REQUIRED"), "Replacement persistent stage is not protected v2");
            }
            var beforeDocuments = new java.util.TreeMap<>(beforeState.documents());
            var afterDocuments = new java.util.TreeMap<>(state.documents());
            beforeDocuments.remove(oldPlan.installationId()); afterDocuments.remove(newPlan.installationId());
            var beforeAssets = new java.util.TreeMap<>(beforeState.assets());
            var afterAssets = new java.util.TreeMap<>(state.assets());
            beforeAssets.remove(oldPlan.installationId()); afterAssets.remove(oldPlan.installationId()); afterAssets.remove(newPlan.installationId());
            require(beforeDocuments.equals(afterDocuments) && beforeAssets.equals(afterAssets),
                    "Replacement protection changed unrelated complete records or assets");
            require(core.runtimeInstallations().lookupRequest(UUID.randomUUID()).status() == LocalProjectStore.RequestStatus.UNKNOWN
                    && core.runtimeInstallations().status() == MinecraftRuntimeInstallations.Status.RECOVERY_REQUIRED,
                    "UNKNOWN released replacement protection");
            oldSource.unchanged(); newSource.unchanged();
            require(originalLegacy.equals(legacyFiles(core)), "Replacement failure changed legacy bytes");
            baseline.verify(core, template, busy ? oldState.teams.stream().map(ServerTeam::getPlayerTeam).toList() : List.of());
            oldState.readinessRefusalObserved = busy;
            oldState.replacementFailureObserved = true;
            oldState.retirementBusy = false;
            failedInstallationForStop = oldState;
        }
        JsonObject report = new JsonObject();
        report.addProperty("status", "PASS");
        report.addProperty("scope", "Q81 " + fault + "; post-CAS failure leaves old runtime invisible, new constructor zero and both actual archives protected; actual core-stop verification pending");
        report.addProperty("physicalChecksUsed", 2);
        report.addProperty("coreStopRetryPending", busy);
        report.addProperty("terminalCleanup", !busy);
        JsonArray cases = new JsonArray();
        cases.add(record("replacement-preflight",
                "exact opaque installation; running, residual participant and null handle rejected before any persistent write, new factory callback or old retirement; old state restored"));
        cases.add(record(busy ? "replacement-old-retirement-busy" : cancel ? "replacement-post-cas-cancel" : "replacement-terminal-cleanup-failure",
                "post-CAS exact failure; no old visibility, zero new constructors, construction permission unavailable during retirement, persistent RECOVERY_REQUIRED v2 with both exact archive bytes; UNKNOWN does not release protection"));
        report.add("cases", cases);
        return report;
    }

    private static void replacementPreflight(FPSMCore core, ExtensionRegistry registry, InstallationBundle<?> bundle,
            InstallationPlan plan, MinecraftRuntimeInstallations.InstalledRuntime installed, State oldState,
            State newState, WorldBinding binding, WorldBindingCheckResult check) throws IOException {
        var controller = core.runtimeInstallations();
        var records = Map.copyOf(controller.records());
        UUID head = controller.lookupRequest(UUID.randomUUID()).currentCommitId();
        require(controller.replacementStatus(installed) == MinecraftRuntimeInstallations.ReplacementStatus.READY,
                "Stopped exact installation should be replaceable");
        UUID request = UUID.randomUUID();
        try {
            var started = BaseMap.class.getDeclaredField("isStart");
            started.setAccessible(true);
            boolean original = started.getBoolean(oldState.map);
            try {
                started.setBoolean(oldState.map, true);
                require(controller.replacementStatus(installed) == MinecraftRuntimeInstallations.ReplacementStatus.RUNNING,
                        "Running installation was not diagnosed");
                require(caught(() -> {
                    try { controller.replace(core, registry, bundle, plan, installed, binding, check, request, () -> false); }
                    catch (IOException failure) { throw new UncheckedIOException(failure); }
                }) instanceof IllegalStateException, "Running installation accepted replacement");
            } finally { started.setBoolean(oldState.map, original); }
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        var team = oldState.map.getMapTeams().getTeamsWithSpectator().iterator().next();
        UUID participant = UUID.randomUUID();
        var player = new net.ptcrys.fpsmatch.core.data.PlayerData(participant, net.minecraft.network.chat.Component.literal("replacement-residue"));
        require(team.getPlayers().putIfAbsent(participant, player) == null, "Synthetic participant collided");
        try {
            require(controller.replacementStatus(installed) == MinecraftRuntimeInstallations.ReplacementStatus.PARTICIPANTS,
                    "Residual participant was not diagnosed");
            require(caught(() -> {
                try { controller.replace(core, registry, bundle, plan, installed, binding, check, request, () -> false); }
                catch (IOException failure) { throw new UncheckedIOException(failure); }
            }) instanceof IllegalStateException, "Residual participant accepted replacement");
        } finally { require(team.getPlayers().remove(participant, player), "Synthetic participant restoration failed"); }
        expectLease("invalid_input", () -> {
            try { controller.replace(core, registry, bundle, plan, (MinecraftRuntimeInstallations.InstalledRuntime) null, binding, check, request, () -> false); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        });
        require(controller.records().equals(records) && controller.captureInstalled(records.get(plan.key())) == installed
                && controller.lookupRequest(request).status() == LocalProjectStore.RequestStatus.UNKNOWN
                && head.equals(controller.lookupRequest(request).currentCommitId())
                && published(core, oldState.map) && oldState.releases == 0 && oldState.readinessCalls == 0,
                "Rejected replacement changed old installation or persistent ownership");
        require(newState.dimensions == 0 && newState.constructors == 0, "Rejected replacement reached the new native factory");
        oldState.assertConsumersOpen();
    }

    static JsonObject assertFailedInstallationStopped() {
        State state = failedInstallationForStop;
        require(state != null && (state.publicationHeadChanged || state.replacementFailureObserved) && (state.readinessRefusalObserved || state.mode.equals("replacement-post-cas-cancel")
                    || state.mode.equals("replacement-retirement-cleanup")),
                "No failed published installation was retained for core-stop retry");
        state.assertReleased();
        require(!published(state.core, state.map), "Stopped failed installation remains visible");
        JsonObject result = record(state.readinessRefusalObserved ? "failed-installation-core-stop-retry" : "failed-installation-core-stop-terminal",
                state.readinessRefusalObserved ? "actual core-stop retried retained OPEN lease after BUSY cleared; consumers and scoreboard retired before one shared release" :
                "actual core-stop preserved terminal retirement; consumers and scoreboard retired before one shared release; cleanup not repeated");
        if (state.mode.startsWith("replacement-")) require(state.readinessCalls == 1, "Actual stop repeated terminal readiness");
        result.addProperty("releaseCount", state.releases);
        result.addProperty("consumerClosureObservedBeforeRelease", state.consumerClosureObserved);
        result.addProperty("scoreboardRemovalObservedBeforeRelease", state.scoreboardRemovalObserved);
        failedInstallationForStop = null;
        return result;
    }

    static List<PlayerTeam> failedInstallationScoreboardTeams() {
        State state = failedInstallationForStop;
        if (state == null || state.mode.equals("replacement-post-cas-cancel") || state.mode.equals("replacement-retirement-cleanup")) return List.of();
        require(state.mapContainer != null && !state.mapContainer.isClosed(),
                "No OPEN failed installation awaits scoreboard verification");
        return state.teams.stream().map(ServerTeam::getPlayerTeam).toList();
    }

    private static InstallationPlan installationPlan(InstallationBundle<String> bundle, WorldBinding binding) {
        return bundle.plan(UUID.randomUUID(), new InstallationPlan.Key(CSDeathMatchMap.TYPE, freshName()), FACTORY,
                "1.20.1", binding.dimensions());
    }

    private static Map<String, String> legacyFiles(FPSMCore core) {
        Path root = core.getFPSMDataManager().getLevelDataPath();
        Map<String, String> result = new java.util.TreeMap<>();
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return result;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.filter(value -> Files.isRegularFile(value, LinkOption.NOFOLLOW_LINKS)).toList())
                result.put(root.relativize(path).toString(), java.util.HexFormat.of().formatHex(Files.readAllBytes(path)));
            return result;
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }

    private static ExtensionRegistry registry(State state, String variant) {
        ApiVersion api = new ApiVersion(1, 0);
        ExtensionRegistryBuilder builder = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        builder.define(DocumentTypes.KIND);
        builder.define(ResourceProducers.KIND);
        builder.define(ResourceContentValidators.KIND);
        builder.define(SavedRuntimeAdapters.KIND);
        builder.addModule(new ModuleSpec(OWNER, "1", api, Set.of(), Set.of()));
        builder.addModule(new ModuleSpec(OTHER, "1", api, Set.of(OWNER), Set.of()));
        ContributionKey documentKey = new ContributionKey(DocumentTypes.KIND.id(), TYPE);
        builder.add(DocumentTypes.KIND, new Contribution(documentKey, OWNER, Contribution.Side.COMMON, Set.of()), new StringDocument());
        builder.add(SavedRuntimeAdapters.KIND, new Contribution(new ContributionKey(SavedRuntimeAdapters.KIND.id(), ADAPTER),
                OWNER, Contribution.Side.COMMON, Set.of(documentKey)), new StringAdapter());
        EditorId adapterId = variant.equals("missing-adapter") ? EditorId.parse("probeq79:absent") : ADAPTER;
        if (variant.equals("wrong-class")) {
            NativeMapFactories.register(builder, FACTORY, OWNER, new NativeMapFactory<>(ADAPTER, Object.class,
                    value -> { state.dimensions++; return Set.of(MAIN); },
                    (value, target, name, cancelled) -> { state.constructors++; throw new AssertionError("Wrong class constructed"); }));
        } else {
            NativeMapFactory<String> factory = new NativeMapFactory<>(adapterId, String.class,
                    value -> { require(value.equals("saved q79"), "Factory did not receive published String value"); state.dimensions++; return Set.of(MAIN); },
                    (value, target, name, cancelled) -> {
                        state.constructors++;
                        MapConstructionScope.acquire(() -> state, State::release);
                        if (state.mode.equals("installation-drift") || state.mode.equals("installation-publication-failure")) {
                            state.map = new InstallationProbeMap(target.level(MAIN), name,
                                    new AreaData(state.template.getMapArea().pos1(), state.template.getMapArea().pos2()), state);
                        } else {
                            state.map = CSDeathMatchMap.createConfigured(target.level(MAIN),
                                    state.mode.equals("wrong-name") ? name + "_wrong" : name,
                                    new AreaData(state.template.getMapArea().pos1(), state.template.getMapArea().pos2()),
                                    MapInitialConfiguration.capture(state.template.configToJson().deepCopy()));
                        }
                        state.captureConsumers();
                        if (state.mode.equals("installation-legacy")) state.checkInstallationPersistence();
                        if (state.mode.startsWith("constructor-")) raise(state.primary);
                        if (state.mode.equals("null-result")) return null;
                        if (state.mode.equals("early-games")) state.publishOwnDiagnostic();
                        if (state.mode.equals("adopt-busy")) state.legacy = state.map.openLegacyPersistence();
                        Runnable verify = () -> {
                            state.verified = true;
                            if (state.mode.startsWith("verify-") && !state.mode.equals("verify-closes-map")) raise(state.primary);
                            if (state.mode.equals("verify-closes-map")) state.mapContainer.close();
                        };
                        return state.mode.startsWith("retirement-busy-") || state.mode.equals("installation-publication-failure")
                                || state.mode.startsWith("replacement-")
                                ? new NativeMapBuild(state.map, state::release, verify, () -> {
                                    if (state.mode.startsWith("replacement-") && !state.readinessRefusalObserved) {
                                        state.readinessCalls++;
                                        state.withdrawalObservedBeforeReadiness = !published(state.core, state.map);
                                        require(state.withdrawalObservedBeforeReadiness, "Replacement old map still visible at retirement");
                                        expectLease("busy", () -> state.core.requireUnoccupiedMapName(CSDeathMatchMap.TYPE, state.map.mapName));
                                        state.replacementConstructionBusyObserved = true;
                                        if (state.retirementBusy) throw state.installationBusyFailure;
                                    }
                                    if (state.retirementBusy) {
                                        if (state.mode.equals("installation-publication-failure")) {
                                            state.withdrawalObservedBeforeReadiness = !published(state.core, state.map);
                                            require(state.withdrawalObservedBeforeReadiness, "Failed installed map was still visible when retirement refused");
                                            throw state.installationBusyFailure;
                                        }
                                        raise(state.primary);
                                    }
                                })
                                : new NativeMapBuild(state.map, state::release, verify);
                    });
            NativeMapFactories.register(builder, FACTORY, variant.equals("wrong-owner") ? OTHER : OWNER, factory);
            if (variant.equals("duplicate")) NativeMapFactories.register(builder, FACTORY, OWNER, factory);
        }
        return builder.freeze();
    }

    private static Fixture fixture(Path directory, ExtensionRegistry registry) throws IOException {
        LocalProjectStore store = LocalProjectStore.create(directory);
        try {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Q79 String factory fixture",
                    Map.of(OWNER.toString(), "1"), Map.of(), Map.of(), null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 4)) {
                session.createWithValue(DOCUMENT, TYPE, String.class, "String factory input", "saved q79");
                session.enqueueSave(access.prepare(session.captureSave(Set.of(DOCUMENT))));
                var job = session.dispatchSave().orElseThrow().job().orElseThrow();
                require(session.completeSave(job, access.publish(job)), "Public session save did not publish");
            }
            LoadedProject source = access.readValidated(registry, () -> false);
            PreparedRuntime<String> prepared = access.prepareValidatedRuntime(source, registry, DOCUMENT, ADAPTER, String.class, () -> false);
            require(prepared.source() == source && prepared.value().equals("saved q79"), "Preparation did not retain actual saved source");
            return new Fixture(store, access, source, prepared, source.documentBytes(DOCUMENT));
        } catch (IOException | RuntimeException | Error failure) {
            try { store.close(); } catch (IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    private record Fixture(LocalProjectStore store, LocalProjectAccess access, LoadedProject source,
                           PreparedRuntime<String> prepared, byte[] savedBytes) implements AutoCloseable {
        void unchanged() throws IOException {
            require(prepared.source() == source && source.saved().equals(store.load())
                    && source.saved().equals(access.read().saved())
                    && Arrays.equals(savedBytes, source.documentBytes(DOCUMENT))
                    && Arrays.equals(savedBytes, access.read().documentBytes(DOCUMENT)), "Factory mutated saved preparation/source bytes");
        }
        @Override public void close() throws IOException { store.close(); }
    }

    private static final class StringDocument implements DocumentType<String> {
        @Override public Class<String> valueType() { return String.class; }
        @Override public EditorId codecId() { return EditorId.parse("probeq79:utf8"); }
        @Override public int schemaVersion() { return 1; }
        @Override public Set<Integer> readableSchemas() { return Set.of(1); }
        @Override public String create() { return "new"; }
        @Override public String decode(int schema, byte[] payload) { return new String(payload, StandardCharsets.UTF_8); }
        @Override public String snapshot(String value) { return value; }
        @Override public List<Problem> validate(String value) { return List.of(); }
        @Override public byte[] encode(String value) { return value.getBytes(StandardCharsets.UTF_8); }
        @Override public DocumentDependencies dependencies(String value) { return new DocumentDependencies(Set.of(), Set.of(), Set.of()); }
    }

    private static final class StringAdapter implements SavedRuntimeAdapter<String, String> {
        @Override public EditorId documentType() { return TYPE; }
        @Override public Class<String> inputType() { return String.class; }
        @Override public Class<String> resultType() { return String.class; }
        @Override public SavedRuntimeAdapter<String, String> bind(ExtensionRegistry registry) { return this; }
        @Override public String prepare(SavedRuntimeInput<String> input, BooleanSupplier cancelled) { return input.content(); }
    }

    /** A legal generic extension with an intentionally unstable overridable type observation. */
    private static final class InstallationProbeMap extends BaseMap {
        private final State state;
        InstallationProbeMap(ServerLevel level, String name, AreaData area, State state) {
            super(level, name, area);
            this.state = state;
        }
        @Override public boolean victoryGoal() { return false; }
        @Override public String getGameType() {
            if (state == null || !hasRuntimeOwnership()) return CSDeathMatchMap.TYPE;
            int read = ++state.ownedTypeReads;
            if (state.mode.equals("installation-drift") && read > 2) return "q80_drifted_type";
            if (state.mode.equals("installation-publication-failure") && read == 2) {
                Path current = state.core.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                        .resolve(".editor-platform/installations/CURRENT");
                try {
                    byte[] previous = Files.readAllBytes(current);
                    byte[] changed = Arrays.copyOf(previous, previous.length + 1);
                    changed[changed.length - 1] = '\n';
                    Files.write(current, changed);
                    state.publicationHeadChanged = true;
                } catch (IOException failure) { throw new UncheckedIOException(failure); }
            }
            return CSDeathMatchMap.TYPE;
        }
    }

    private static final class State {
        final FPSMCore core;
        final CSDeathMatchMap template;
        final String mode;
        final Throwable primary;
        final RuntimeException cleanupFailure = new IllegalStateException("q79 cleanup");
        final RuntimeMapLeaseException installationBusyFailure = new RuntimeMapLeaseException(RuntimeMapLeaseException.Reason.BUSY);
        BaseMap map;
        CapabilityMap<?, ?> mapContainer;
        List<ServerTeam> teams;
        final List<CapabilityMap<?, ?>> teamContainers = new ArrayList<>();
        BaseMap.LegacyPersistence legacy;
        List<BaseMap> publishedList;
        boolean createdGameList, verified, consumerClosureObserved, scoreboardRemovalObserved;
        boolean retirementBusy, readinessRefusalObserved;
        boolean installationPersistenceObserved, publicationHeadChanged, withdrawalObservedBeforeReadiness;
        boolean replacementFailureObserved, replacementConstructionBusyObserved;
        int readinessCalls;
        int ownedTypeReads;
        int dimensions, constructors, releases;
        State(FPSMCore core, CSDeathMatchMap template, String mode) {
            this.core = core; this.template = template; this.mode = mode;
            primary = mode.endsWith("error") ? new AssertionError("q79 " + mode) : new IllegalArgumentException("q79 " + mode);
        }
        void captureConsumers() {
            mapContainer = map.getCapabilityMap();
            teams = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
            for (ServerTeam team : teams) teamContainers.add(team.getCapabilityMap());
            require(!mapContainer.isClosed(), "Constructed map consumer already closed");
            for (ServerTeam team : teams) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "Candidate scoreboard identity absent at construction");
        }
        void checkInstallationPersistence() {
            require(!map.hasRuntimeOwnership() && core.runtimeInstallations().isInstallationConstruction(),
                    "Persistence gate was not tested before adoption inside installation construction");
            Path config = map.getConfigFile().toPath();
            require(!Files.exists(config, LinkOption.NOFOLLOW_LINKS), "Fresh installation already has an old config file");
            Map<String, String> before = legacyFiles(core);
            expectLease("owned_definition", map::saveConfig);
            expectLease("owned_definition", () -> core.getFPSMDataManager().saveData(map, map.mapName, true));
            expectLease("owned_definition", () -> core.getFPSMDataManager().saveDataAtomic(map, map.mapName));
            expectLease("owned_definition", () -> { BaseMap.LegacyPersistence scope = map.openLegacyPersistence(); scope.close(); });
            require(!Files.exists(config, LinkOption.NOFOLLOW_LINKS) && before.equals(legacyFiles(core)),
                    "Pre-adoption old writer created or modified legacy persistence bytes");
            installationPersistenceObserved = true;
        }
        void release() {
            require(mapContainer != null && mapContainer.isClosed(), "Shared release ran before map consumer close");
            for (CapabilityMap<?, ?> container : teamContainers) require(container.isClosed(), "Shared release ran before team consumer close");
            consumerClosureObserved = true;
            for (ServerTeam team : teams) require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == null, "Shared release ran before exact candidate scoreboard removal");
            scoreboardRemovalObserved = true;
            releases++;
            require(releases == 1, "Shared resource released more than once");
            if (mode.equals("verify-with-cleanup-failure") || mode.equals("replacement-retirement-cleanup")) throw cleanupFailure;
        }
        void assertConsumersOpen() {
            require(mapContainer != null && !mapContainer.isClosed(), "Readiness refusal closed map consumer");
            for (CapabilityMap<?, ?> container : teamContainers)
                require(!container.isClosed(), "Readiness refusal closed team consumer");
            for (ServerTeam team : teams)
                require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(),
                        "Readiness refusal removed or replaced exact candidate scoreboard team");
        }
        void assertReleased() {
            require(releases == 1 && consumerClosureObserved && scoreboardRemovalObserved,
                    "Cleanup/order assertions not observed in " + mode);
            require(mapContainer.isClosed(), "Map reopened after retirement");
            for (CapabilityMap<?, ?> container : teamContainers) require(container.isClosed(), "Team reopened after retirement");
        }
        void publishOwnDiagnostic() {
            publishedList = core.getAllMaps().get(map.getGameType());
            if (publishedList == null) {
                createdGameList = true;
                publishedList = new ArrayList<>();
                core.getAllMaps().put(map.getGameType(), publishedList);
            }
            publishedList.add(map);
        }
        void removeOwnPublication() {
            require(publishedList != null && publishedList.removeIf(value -> value == map), "Forbidden publication identity missing");
            if (createdGameList) require(publishedList.isEmpty() && core.getAllMaps().remove(map.getGameType(), publishedList), "Diagnostic game group gained foreign content");
        }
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
        void verify(FPSMCore core, CSDeathMatchMap template) { verify(core, template, List.of()); }
        void verify(FPSMCore core, CSDeathMatchMap template, List<PlayerTeam> additionalTeams) {
            require(lists.keySet().equals(core.getAllMaps().keySet()), "Original GAMES types changed");
            lists.forEach((type, maps) -> {
                require(core.getAllMaps().get(type) == maps && maps.size() == contents.get(type).size(), "Original GAMES list changed");
                for (int i = 0; i < maps.size(); i++) require(maps.get(i) == contents.get(type).get(i), "Original map identity/order changed");
            });
            Map<String, PlayerTeam> expectedAdditional = new LinkedHashMap<>();
            for (PlayerTeam team : additionalTeams) require(!scoreboard.containsKey(team.getName())
                    && expectedAdditional.put(team.getName(), team) == null, "Additional scoreboard identity collides with baseline");
            require(core.getServer().getScoreboard().getTeamNames().size() == scoreboard.size() + expectedAdditional.size(), "Scoreboard team count changed");
            scoreboard.forEach((name, team) -> require(core.getServer().getScoreboard().getPlayerTeam(name) == team
                    && Set.copyOf(team.getPlayers()).equals(members.get(name)), "Original scoreboard identity/members changed"));
            expectedAdditional.forEach((name, team) -> require(core.getServer().getScoreboard().getPlayerTeam(name) == team,
                    "Allowed additional scoreboard identity changed"));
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

    private static boolean published(FPSMCore core, BaseMap map) {
        return core.getAllMaps().values().stream().flatMap(List::stream).anyMatch(value -> value == map);
    }
    private static String freshName() { return "q79_" + UUID.randomUUID().toString().replace("-", ""); }
    private static JsonObject record(String name, String assertions) {
        JsonObject result = new JsonObject(); result.addProperty("case", name); result.addProperty("status", "PASS");
        result.addProperty("assertions", assertions); return result;
    }
    private static void diagnostic(String reason, Runnable action) {
        Throwable caught = caught(action);
        require(caught instanceof DocumentCodecException, "Expected typed native factory refusal " + reason + ", got " + caught);
        List<Problem> problems = ((DocumentCodecException) caught).problems();
        require(problems.size() == 1 && problems.get(0).code().equals(EditorId.parse("editor:native_map/" + reason))
                && problems.get(0).severity() == Problem.Severity.ERROR && problems.get(0).message() instanceof TextContent.Message,
                "Wrong native factory diagnostic for " + reason);
    }
    private static void expectLease(String reason, Runnable action) {
        Throwable caught = caught(action);
        require(caught instanceof RuntimeMapLeaseException && caught.getMessage().equals("editor:runtime_map/" + reason), "Wrong lease refusal " + reason + ": " + caught);
    }
    private static void same(Throwable expected, Runnable action) { require(caught(action) == expected, "Callback exception identity replaced"); }
    private static Throwable caught(Runnable action) {
        try { action.run(); } catch (RuntimeException | Error failure) { return failure; }
        throw new IllegalStateException("Expected rejection, operation returned normally");
    }
    private static void raise(Throwable failure) {
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
        throw new IllegalStateException("Expected RuntimeException/Error", failure);
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
