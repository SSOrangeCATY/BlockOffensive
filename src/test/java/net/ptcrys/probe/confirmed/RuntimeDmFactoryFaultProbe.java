package net.ptcrys.probe.confirmed;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.blockoffensive.editor.host.v1201.runtime.BoDmRuntimeFactory;
import net.ptcrys.blockoffensive.editor.host.v1201.runtime.BoDmSavedRuntimeAdapter;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoding;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.fpsmatch.common.capability.team.ShopCapability;
import net.ptcrys.fpsmatch.common.capability.team.StartKitsCapability;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.RuntimeMapLease;
import net.ptcrys.fpsmatch.core.RuntimeMapLeaseException;
import net.ptcrys.fpsmatch.core.capability.CapabilityMap;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.data.Setting;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.map.MapConstructionScope;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeChangeItemModule;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeItemException;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeItemTemplates;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeKitTemplates;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeShopSlot;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapBuild;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactories;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactory;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.PreparedRuntime;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.worldaccess.WorldBinding;
import net.ptcrys.fpsmatch.editor.core.worldaccess.WorldBindingCheckResult;
import org.joml.Vector3f;

/** Domain-verifier faults and one complete generic/native retirement-reentry path. */
final class RuntimeDmFactoryFaultProbe {
    private RuntimeDmFactoryFaultProbe() { }

    static JsonObject run(FPSMCore core, ExtensionRegistry registry, LocalProjectAccess access,
                          PreparedRuntime<BoDmRuntimeEncoding> saved, WorldBinding binding,
                          java.util.function.Supplier<WorldBindingCheckResult> freshCheck) throws IOException {
        guard(core, registry, access, saved, binding, freshCheck);
        NativeMapFactory<BoDmRuntimeEncoding> factory = factory(registry);
        Baseline baseline = new Baseline(core);
        JsonArray domain = new JsonArray();
        for (String mode : List.of("last-false-setting", "poison-setting-equals", "poison-blockpos", "poison-vector")) {
            WorldBindingCheckResult check = freshCheck.get();
            Capture[] observed = {null};
            PoisonEquals[] poisonEquals = {null};
            PoisonBlockPos[] poisonPosition = {null};
            PoisonVector3f[] poisonColor = {null};
            Throwable failure = caught(() -> MapConstructionScope.construct(() -> core.withConfirmedWorld(
                    binding, check, saved.value().requiredDimensions(), target -> {
                        NativeMapBuild build = factory.constructor().construct(saved.value(), target, freshName(), () -> false);
                        require(build != null && build.map().getClass() == CSDeathMatchMap.class, "Actual BO factory result required");
                        CSDeathMatchMap map = (CSDeathMatchMap) build.map();
                        observed[0] = new Capture(core, map);
                        switch (mode) {
                            case "last-false-setting" -> {
                                BooleanSupplier lastFalse = () -> { changeMatchTime(map); return false; };
                                require(!lastFalse.getAsBoolean(), "Diagnostic final cancellation callback must return false");
                            }
                            case "poison-setting-equals" -> {
                                PoisonEquals poison = new PoisonEquals(map);
                                poisonEquals[0] = poison;
                                injectDisplayName(map, poison);
                            }
                            case "poison-blockpos" -> {
                                AreaData original = map.getMapArea();
                                PoisonBlockPos poison = new PoisonBlockPos(original.pos1(), map);
                                poisonPosition[0] = poison;
                                map.setMapArea(new AreaData(poison, original.pos2()));
                                require(map.getMapArea().pos1() == poison, "AreaData did not retain explicit immutable poison position");
                            }
                            case "poison-vector" -> {
                                PoisonVector3f poison = new PoisonVector3f(map);
                                poisonColor[0] = poison;
                                map.getCT().setColor(poison);
                                require(map.getCT().getColorVec3f() == poison, "Team did not retain exact injected color");
                            }
                            default -> throw new AssertionError("Unknown fault mode");
                        }
                        build.verify().run();
                        throw new AssertionError("Domain verifier accepted injected fault: " + mode);
                    })));
            invalidResult(failure);
            require(observed[0] != null, "Domain case failed before real candidate capture");
            observed[0].assertRetired();
            int callbacks = 0;
            if (poisonEquals[0] != null) callbacks = poisonEquals[0].calls;
            if (poisonPosition[0] != null) callbacks = poisonPosition[0].equalsCalls;
            if (poisonColor[0] != null) callbacks = poisonColor[0].componentCalls;
            require(callbacks == 0, "Domain verifier invoked poison equals/component callback in " + mode);
            baseline.verify(core);
            JsonObject item = new JsonObject();
            item.addProperty("case", mode);
            item.addProperty("status", "PASS");
            item.addProperty("path", "Direct registered domain constructor + verifier inside production construction/world scope; no generic candidate handoff");
            item.addProperty("typedInvalidResult", true);
            item.addProperty("poisonCallbackCalls", callbacks);
            item.addProperty("capturedConsumersAndScoreboardRetiredByProductionRollback", true);
            item.addProperty("capturedTemplateHandlesClosed", observed[0].handles.size());
            domain.add(item);
        }
        JsonObject busy = nativeRetirement(core, registry, access, saved, binding, freshCheck.get());
        baseline.verify(core);
        JsonObject report = new JsonObject();
        report.addProperty("status", "PASS");
        report.add("domainVerifierCases", domain);
        report.add("genericNativeRetirementCase", busy);
        report.addProperty("sourceFileVerification", "Outer complete-DM fixture owns commit/blob/file-set comparison; this helper writes no source files");
        report.addProperty("uncovered", "Installation, restart, gameplay and core-stop acceptance (separate lifecycle case)");
        return report;
    }

    private static JsonObject nativeRetirement(FPSMCore core, ExtensionRegistry registry, LocalProjectAccess access,
            PreparedRuntime<BoDmRuntimeEncoding> saved, WorldBinding binding, WorldBindingCheckResult check) throws IOException {
        JsonObject evidence = new JsonObject();
        try (NativeFixture fixture = new NativeFixture()) {
            // Registration precedes native preparation, so encoding and construction see the same cap payload.
            PreparedRuntime<BoDmRuntimeEncoding> prepared = access.prepareValidatedRuntime(saved.source(), registry,
                    saved.documentId(), BoDmSavedRuntimeAdapter.ID, BoDmRuntimeEncoding.class, () -> false);
            require(prepared.source() == saved.source() && prepared.preparedWith(registry)
                    && prepared.documentId().equals(saved.documentId()), "Native reprepare changed fixed source/provenance");
            evidence.addProperty("repreparedFromExactOriginalSource", true);
            var candidate = NativeMapFactories.construct(registry, BoDmRuntimeFactory.ID, prepared,
                    core, binding, check, freshName(), () -> false);
            CSDeathMatchMap map = (CSDeathMatchMap) candidate.map();
            RuntimeMapLease lease = candidate.lease();
            Capture captured;
            Throwable primary = null;
            try {
                captured = new Capture(core, map);
                RuntimeKitTemplates kits = map.getCT().getCapabilityMap().get(StartKitsCapability.class)
                        .orElseThrow().runtimeKits().orElseThrow();
                require(!kits.templates().isEmpty(), "Complex fixture requires nonempty CT kit template list");
                fixture.arm(() -> {
                    try { candidate.close(); }
                    catch (RuntimeException | Error failure) { fixture.observedFailure = failure; }
                });
                // Forge lazily initializes caps and ItemStack.CODEC does not serialize them.
                // Invoke the existing package-private inspection only for this diagnostic;
                // initialize/save its temporary copy without exposing a production raw getter.
                CompoundTag encoded = inspectNative(kits);
                fixture.disarm();
                require(encoded.contains("id") && encoded.getByte("Count") > 0,
                        "Native inspection did not save a nonempty temporary stack");
                require(fixture.callbackCount == 1 && fixture.observedFailure instanceof RuntimeItemException
                        && fixture.observedFailure.getMessage().equals("editor:runtime_items/busy"),
                        "Native serializeNBT retirement reentry did not return the exact owner BUSY diagnostic: callbacks="
                                + fixture.callbackCount + ", observed=" + fixture.observedFailure);
                require(fixture.observedFailure.getSuppressed().length == 0, "Unexpected cleanup occurred on busy refusal");
                require(candidate.map() == map && candidate.preparation() == prepared && candidate.lease() == lease,
                        "Native busy refusal changed exact Candidate observations");
                lease.requireOpen();
                captured.assertOpen();
                require(map.hasRuntimeOwnership() && !published(core, map), "Native busy refusal lost ownership or published candidate");
                evidence.addProperty("serializeNbtRetirementCallbackCount", fixture.callbackCount);
                evidence.addProperty("busyCode", fixture.observedFailure.getMessage());
                evidence.addProperty("busyFailureClass", fixture.observedFailure.getClass().getName());
                evidence.addProperty("busyFailureIdentityDisplayOnly", Integer.toHexString(System.identityHashCode(fixture.observedFailure)));
                evidence.addProperty("candidateLeaseAndAllCapturedConsumersStayedOpen", true);
                evidence.addProperty("exactCandidateScoreboardObjectsSurvivedBusyRefusal", true);
                evidence.add("directShopPublication", publishingRetirement(candidate, map, lease, captured, kits));
            } catch (RuntimeException | Error failure) {
                primary = failure;
                throw failure;
            } finally {
                fixture.disarm();
                try { candidate.close(); }
                catch (RuntimeException | Error cleanup) {
                    if (primary == null) throw cleanup;
                    if (primary != cleanup) primary.addSuppressed(cleanup);
                }
            }
            candidate.close();
            expectClosedLease(candidate::map);
            expectClosedLease(candidate::preparation);
            expectClosedLease(candidate::lease);
            expectClosedLease(lease::requireOpen);
            captured.assertRetired();
            fixture.requireAllNonSingletonInvalidated();
            evidence.addProperty("sameCandidateRetryRetiredAndRepeatedCloseWasIdempotent", true);
            evidence.addProperty("retainedTemplateHandlesClosed", captured.handles.size());
            evidence.addProperty("trackedNonEMPTYNativeStacksAllInvalidated", true);
            evidence.addProperty("status", "PASS");
            evidence.addProperty("path", "Full saved reprepare -> generic factory -> existing Template.inspect (diagnostic reflection) -> temporary cap materialization/native save -> serializeNBT reentrant candidate.close -> BUSY -> owner retry");
        }
        evidence.addProperty("exactAttachListenerUnregistered", true);
        return evidence;
    }

    private static CompoundTag inspectNative(RuntimeKitTemplates kits) {
        int index = 0;
        while (index < kits.templates().size() && kits.isEmpty(index)) index++;
        require(index < kits.templates().size(), "Nonempty native template required");
        var template = kits.templates().get(index);
        java.util.function.Function<ItemStack, CompoundTag> observer = stack -> {
            stack.getCapability(net.minecraftforge.common.capabilities.ForgeCapabilities.ITEM_HANDLER);
            return stack.save(new CompoundTag());
        };
        try {
            var inspect = RuntimeItemTemplates.Template.class.getDeclaredMethod("inspect", java.util.function.Function.class);
            inspect.setAccessible(true);
            return (CompoundTag) inspect.invoke(template, observer);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            Throwable original = failure.getCause();
            if (original instanceof RuntimeException runtime) throw runtime;
            if (original instanceof Error error) throw error;
            throw new IllegalStateException("Unexpected checked inspection failure", original);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Diagnostic template inspection unavailable", failure);
        }
    }

    /** Call the actual runtime shop directly, outside capability lifecycle scopes. */
    @SuppressWarnings("rawtypes")
    private static JsonObject publishingRetirement(NativeMapFactories.Candidate candidate, CSDeathMatchMap map,
            RuntimeMapLease lease, Capture captured, RuntimeKitTemplates kits) {
        return publishingRetirement(map, kits, candidate::close, () -> {
            require(candidate.map() == map && candidate.lease() == lease, "Publishing refusal changed candidate");
            lease.requireOpen();
            captured.assertOpen();
        }).evidence();
    }

    @FunctionalInterface
    interface PublishingAction { void run() throws IOException; }

    record PublishingRetirement(Throwable failure, JsonObject evidence) { }

    /** Observe the real shop's publishing BUSY while the shared template owner is idle. */
    @SuppressWarnings("rawtypes")
    static PublishingRetirement publishingRetirement(CSDeathMatchMap map, RuntimeKitTemplates kits,
            PublishingAction operation, Runnable assertOpen) {
        var shop = map.getCT().getCapabilityMap().get(ShopCapability.class).orElseThrow().runtimeShop().orElseThrow();
        UUID id = UUID.randomUUID();
        int[] calls = {0};
        Throwable[] observed = {null};
        Consumer<net.ptcrys.fpsmatch.common.event.FPSMShopEvent.DataInit> listener = event -> {
            if (event.getShop() != shop || !event.getPlayerUUID().equals(id)) return;
            calls[0]++;
            kits.requireAvailable(); // owner is idle: BUSY must come from shop.publishing.
            try { operation.run(); }
            catch (IOException | RuntimeException | Error failure) { observed[0] = failure; }
            require(observed[0] instanceof RuntimeItemException
                    && observed[0].getMessage().equals("editor:runtime_items/busy")
                    && observed[0].getSuppressed().length == 0, "Direct publishing retirement did not refuse BUSY");
            assertOpen.run();
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            var data = shop.getDefaultAndPutData(id, true);
            require(calls[0] == 1 && observed[0] != null, "Exact publishing callback was not observed once");
            require(shop.getPlayerShopDataSafe(id).orElseThrow() == data && shop.getPlayersData().size() == 1,
                    "Publishing did not commit the exact new player data");
            kits.requireAvailable();
            assertOpen.run();
        } finally { MinecraftForge.EVENT_BUS.unregister(listener); }
        JsonObject result = new JsonObject();
        result.addProperty("status", "PASS");
        result.addProperty("exactShopAndPlayerCallbacks", calls[0]);
        result.addProperty("ownerIdleDuringCallback", true);
        result.addProperty("busyCode", observed[0].getMessage());
        result.addProperty("candidateLeaseConsumersScoreboardStayedOpen", true);
        result.addProperty("exactPlayerDataCommittedAfterCallback", true);
        result.addProperty("exactListenerUnregistered", true);
        return new PublishingRetirement(observed[0], result);
    }

    private static void guard(FPSMCore core, ExtensionRegistry registry, LocalProjectAccess access,
            PreparedRuntime<BoDmRuntimeEncoding> saved, WorldBinding binding, java.util.function.Supplier<WorldBindingCheckResult> freshCheck) throws IOException {
        require(core != null && core.isActive() && core.getServer().isSameThread() && FPSMCore.getInstance() == core,
                "DM fault probe requires exact active server owner");
        Path suppliedGame = FMLLoader.getGamePath();
        for (Path part : suppliedGame) require(!part.toString().equals(".."), "Parent traversal refused");
        Path game = suppliedGame.toAbsolutePath().normalize();
        Path root = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
        require(game.isAbsolute() && game.equals(game.normalize()) && game.equals(game.toRealPath())
                && game.startsWith(root) && game.getNameCount() == root.getNameCount() + 2
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-q76-q78-q79-"),
                "DM fault probe requires authenticated caller's canonical isolated Q79 game");
        require(registry != null && access != null && saved != null && binding != null && freshCheck != null
                && saved.preparedWith(registry) && saved.adapterId().equals(BoDmSavedRuntimeAdapter.ID),
                "Actual BO saved preparation, registry and binding/check required");
    }

    @SuppressWarnings("unchecked")
    private static NativeMapFactory<BoDmRuntimeEncoding> factory(ExtensionRegistry registry) {
        NativeMapFactory<?> found = registry.find(NativeMapFactories.KIND, BoDmRuntimeFactory.ID).orElseThrow();
        Class<?> preparationClass = found.preparationType();
        require(found.getClass() == NativeMapFactory.class && preparationClass == BoDmRuntimeEncoding.class
                && found.adapterId().equals(BoDmSavedRuntimeAdapter.ID), "Actual registered BO factory Class/adapter mismatch");
        return (NativeMapFactory<BoDmRuntimeEncoding>) found;
    }

    private static Setting<?> setting(CSDeathMatchMap map, String name) {
        Setting<?> setting = map.settings().stream().filter(value -> value.getConfigName().equals(name)).findFirst().orElseThrow();
        require(setting.getClass() == Setting.class, "Fault injection requires exact base Setting without on-change callback");
        return setting;
    }
    private static void changeMatchTime(CSDeathMatchMap map) {
        Setting<?> setting = setting(map, "matchTimeLimit");
        Object before = setting.get();
        require(before != null && before.getClass() == Integer.class, "Integer matchTimeLimit required");
        int original = (Integer) before;
        int changed = original == Integer.MAX_VALUE ? original - 1 : original + 1;
        setting.fromJson(new JsonPrimitive(changed));
        require(setting.get() instanceof Integer actual && actual == changed && actual != original, "Integer mutation did not apply");
    }
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void injectDisplayName(CSDeathMatchMap map, PoisonEquals poison) {
        Setting raw = setting(map, "displayName");
        raw.set(poison);
        require(raw.get() == poison, "Raw setting injection did not retain exact poison identity");
    }

    private static final class PoisonEquals {
        final CSDeathMatchMap map;
        int calls;
        PoisonEquals(CSDeathMatchMap map) { this.map = map; }
        @Override public boolean equals(Object ignored) {
            calls++;
            map.setMapArea(new AreaData(new BlockPos(1701, 71, 1701), new BlockPos(1702, 72, 1702)));
            return true;
        }
        @Override public int hashCode() { return System.identityHashCode(this); }
    }
    private static final class PoisonBlockPos extends BlockPos {
        final CSDeathMatchMap map;
        int equalsCalls;
        PoisonBlockPos(BlockPos source, CSDeathMatchMap map) {
            super(source.getX(), source.getY(), source.getZ()); this.map = map;
        }
        @Override public BlockPos immutable() { return this; }
        @Override public boolean equals(Object ignored) { equalsCalls++; changeMatchTime(map); return true; }
        @Override public int hashCode() { return super.hashCode(); }
    }
    private static final class PoisonVector3f extends Vector3f {
        private static final long serialVersionUID = 1L;
        final CSDeathMatchMap map;
        int componentCalls;
        PoisonVector3f(CSDeathMatchMap map) { super(.25f, .55f, 1f); this.map = map; }
        private void poison() { componentCalls++; changeMatchTime(map); }
        @Override public float x() { poison(); return .25f; }
        @Override public float y() { poison(); return .55f; }
        @Override public float z() { poison(); return 1f; }
    }

    private static final class Capture {
        final FPSMCore core;
        final CSDeathMatchMap map;
        final List<CapabilityMap<?, ?>> containers = new ArrayList<>();
        final List<ServerTeam> roster;
        final List<RuntimeItemTemplates.Template> handles = new ArrayList<>();
        Capture(FPSMCore core, CSDeathMatchMap map) {
            this.core = core; this.map = map;
            containers.add(map.getCapabilityMap());
            roster = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
            require(roster.size() == 3, "Real candidate must have three teams");
            Set<RuntimeItemTemplates.Template> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (ServerTeam team : roster) {
                containers.add(team.getCapabilityMap());
                if (team.isSpectator()) continue;
                var kits = team.getCapabilityMap().get(StartKitsCapability.class).orElseThrow().runtimeKits().orElseThrow();
                for (var handle : kits.templates()) if (seen.add(handle)) handles.add(handle);
                var shop = team.getCapabilityMap().get(ShopCapability.class).orElseThrow().runtimeShop().orElseThrow();
                for (var slots : shop.getShopDataByRaw().values()) for (var offered : slots) {
                    require(offered instanceof RuntimeShopSlot, "Real BO shop requires runtime slots");
                    RuntimeShopSlot slot = (RuntimeShopSlot) offered;
                    if (seen.add(slot.currentTemplate())) handles.add(slot.currentTemplate());
                    for (var listener : slot.getListenerModules()) if (listener instanceof RuntimeChangeItemModule change) {
                        if (seen.add(change.defaultTemplate())) handles.add(change.defaultTemplate());
                        if (seen.add(change.changedTemplate())) handles.add(change.changedTemplate());
                    }
                }
            }
            require(!handles.isEmpty(), "Complex factory candidate must expose captured template handles");
            assertOpen();
        }
        void assertOpen() {
            for (var container : containers) require(!container.isClosed(), "Candidate consumer unexpectedly closed");
            for (ServerTeam team : roster)
                require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "Candidate scoreboard identity changed");
        }
        void assertRetired() {
            for (var container : containers) require(container.isClosed() && container.values().isEmpty(), "Production cleanup left consumer open/nonempty");
            for (ServerTeam team : roster)
                require(core.getServer().getScoreboard().getPlayerTeam(team.getFixedName()) == null, "Production cleanup retained candidate scoreboard team");
            require(!published(core, map), "Fault candidate published into GAMES");
            for (var handle : handles) {
                Throwable failure = caught(() -> {
                    ItemStack copied = handle.get();
                    try { /* Unexpected surviving delivery belongs to this diagnostic. */ }
                    finally { if (copied != ItemStack.EMPTY) copied.invalidateCaps(); }
                });
                require(failure instanceof RuntimeItemException && failure.getMessage().equals("editor:runtime_items/closed"), "Retained candidate template owner remains usable");
            }
        }
    }

    /** Empty payload is present consistently during both saved native encoding and construction. */
    private static final class NativeFixture implements AutoCloseable {
        final Thread owner = Thread.currentThread();
        final Set<ItemStack> attached = Collections.newSetFromMap(new IdentityHashMap<>());
        final Set<ItemStack> invalidated = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean closed, armed, fired;
        int callbackCount;
        Runnable callback;
        Throwable observedFailure;
        final Consumer<AttachCapabilitiesEvent<ItemStack>> listener = event -> {
            if (closed || Thread.currentThread() != owner) return;
            ItemStack stack = event.getObject();
            attached.add(stack);
            event.addCapability(java.util.Objects.requireNonNull(ResourceLocation.tryBuild("fpsmatch", "q79_dm_factory_fault_probe")), new ICapabilitySerializable<CompoundTag>() {
                @Override public <T> LazyOptional<T> getCapability(Capability<T> capability, Direction side) { return LazyOptional.empty(); }
                @Override public CompoundTag serializeNBT() {
                    require(Thread.currentThread() == owner, "Native neutral cap serialized on another thread");
                    if (armed && !fired) {
                        fired = true; callbackCount++; callback.run();
                    }
                    return new CompoundTag();
                }
                @Override public void deserializeNBT(CompoundTag tag) { }
            });
            event.addListener(() -> {
                if (closed) return;
                require(Thread.currentThread() == owner, "Native stack invalidated on another thread");
                invalidated.add(stack);
            });
        };
        NativeFixture() { MinecraftForge.EVENT_BUS.addGenericListener(ItemStack.class, listener); }
        void arm(Runnable callback) {
            require(Thread.currentThread() == owner && !closed && !armed && !fired && callback != null, "Invalid native fault arming");
            this.callback = callback; armed = true;
        }
        void disarm() { armed = false; callback = null; }
        void requireAllNonSingletonInvalidated() {
            require(!attached.isEmpty(), "No actual native ItemStack cap attachment observed");
            for (ItemStack stack : attached)
                if (stack != ItemStack.EMPTY) require(invalidated.contains(stack), "Non-EMPTY native temporary/template was not invalidated");
        }
        @Override public void close() {
            require(Thread.currentThread() == owner, "Native cap listener close on wrong thread");
            if (closed) return;
            disarm();
            closed = true;
            try { MinecraftForge.EVENT_BUS.unregister(listener); }
            finally { attached.clear(); invalidated.clear(); }
        }
    }

    private static final class Baseline {
        final Map<String, List<BaseMap>> maps = new LinkedHashMap<>();
        final Map<String, List<BaseMap>> contents = new LinkedHashMap<>();
        final Map<String, PlayerTeam> scoreboard = new LinkedHashMap<>();
        final Map<String, Set<String>> members = new LinkedHashMap<>();
        Baseline(FPSMCore core) {
            core.getAllMaps().forEach((key, value) -> { maps.put(key, value); contents.put(key, List.copyOf(value)); });
            core.getServer().getScoreboard().getPlayerTeams().forEach(team -> {
                scoreboard.put(team.getName(), team); members.put(team.getName(), Set.copyOf(team.getPlayers()));
            });
        }
        void verify(FPSMCore core) {
            require(maps.keySet().equals(core.getAllMaps().keySet()), "Original GAMES groups changed");
            maps.forEach((key, value) -> {
                require(core.getAllMaps().get(key) == value && value.size() == contents.get(key).size(), "Original GAMES list changed");
                for (int i = 0; i < value.size(); i++) require(value.get(i) == contents.get(key).get(i), "Original GAMES map identity/order changed");
            });
            require(core.getServer().getScoreboard().getTeamNames().size() == scoreboard.size(), "Original scoreboard count changed");
            scoreboard.forEach((key, value) -> require(core.getServer().getScoreboard().getPlayerTeam(key) == value
                    && Set.copyOf(value.getPlayers()).equals(members.get(key)), "Original scoreboard identity/members changed"));
        }
    }

    private static void invalidResult(Throwable failure) {
        require(failure instanceof DocumentCodecException codec && codec.problems().size() == 1
                && codec.problems().get(0).code().equals(EditorId.parse("blockoffensive:runtime_factory/invalid_result"))
                && codec.problems().get(0).severity() == Problem.Severity.ERROR
                && codec.problems().get(0).message() instanceof TextContent.Message,
                "Expected exact typed BO domain invalid_result, got " + failure);
    }
    private static void expectClosedLease(Runnable action) {
        Throwable failure = caught(action);
        require(failure instanceof RuntimeMapLeaseException && failure.getMessage().equals("editor:runtime_map/closed"), "Expected closed candidate/lease");
    }
    private static boolean published(FPSMCore core, BaseMap candidate) {
        return core.getAllMaps().values().stream().flatMap(List::stream).anyMatch(value -> value == candidate);
    }
    private static String freshName() { return "q79_fault_" + UUID.randomUUID().toString().replace("-", ""); }
    private static Throwable caught(Runnable action) {
        try { action.run(); } catch (RuntimeException | Error failure) { return failure; }
        throw new AssertionError("Expected actual operation refusal");
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
