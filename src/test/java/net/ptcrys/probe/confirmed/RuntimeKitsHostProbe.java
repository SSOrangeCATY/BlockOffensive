package net.ptcrys.probe.confirmed;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.fpsmatch.common.capability.team.StartKitsCapability;
import net.ptcrys.fpsmatch.common.gamerule.FPSMatchRule;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.data.PlayerData;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.map.MapConstructionScope;
import net.ptcrys.fpsmatch.core.map.MapInitialConfiguration;
import net.ptcrys.fpsmatch.core.persistence.RuntimeItemStackCodec;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeItemException;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeItemTemplates;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeKitTemplates;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.util.FPSMUtil;

/** Synchronous, opt-in real BO consumer evidence. Never publishes a candidate. */
final class RuntimeKitsHostProbe {
    private static final List<String> CASES = List.of("accept", "filter", "checker-runtime", "checker-error",
            "cleanup-suppressed", "cleanup-same", "owner-closed", "capability-destroyed");

    private RuntimeKitsHostProbe() { }

    static JsonObject run(FPSMCore core, CSDeathMatchMap template, ServerPlayer player) {
        Path game = FMLLoader.getGamePath().toAbsolutePath().normalize();
        Path root = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
        require(game.startsWith(root) && game.getNameCount() == root.getNameCount() + 2
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-"),
                "Kits probe requires the isolated q68-q72 game copy");
        require(core.getServer().isSameThread() && core.isActive() && FPSMCore.getInstance() == core,
                "Kits probe requires the active exact server owner");
        require(!(player instanceof FakePlayer) && player.server == core.getServer()
                && core.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                && player.connection != null, "Kits probe requires the connected real player");
        require(template.getServerLevel() == player.serverLevel(), "Kits exact level mismatch");
        Baseline baseline = new Baseline(core, template, player);
        ListTag savedInventory = player.getInventory().save(new ListTag()).copy();
        int selected = player.getInventory().selected;
        var rule = player.level().getGameRules().getRule(FPSMatchRule.RULE_AUTO_SORT_PLAYER_INV);
        boolean autoSort = rule.get();
        JsonObject report = new JsonObject();
        JsonArray cases = new JsonArray();
        Throwable primary = null;
        try {
            rule.set(false, core.getServer());
            for (String name : CASES) {
                cases.add(runCase(name, core, template, player, baseline));
            }
            report.add("cases", cases);
        } catch (RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            Throwable cleanup = primary;
            try {
                player.getInventory().clearContent();
                player.getInventory().load(savedInventory.copy());
                player.getInventory().selected = selected;
                require(savedInventory.equals(player.getInventory().save(new ListTag()))
                        && player.getInventory().selected == selected, "Player inventory NBT restoration failed");
                player.inventoryMenu.broadcastChanges();
            } catch (RuntimeException | Error failure) { cleanup = combine(cleanup, failure); }
            try {
                rule.set(autoSort, core.getServer());
                require(rule.get() == autoSort, "Auto-sort rule restoration failed");
            } catch (RuntimeException | Error failure) { cleanup = combine(cleanup, failure); }
            try { baseline.verify(core, template, player); }
            catch (RuntimeException | Error failure) { cleanup = combine(cleanup, failure); }
            if (primary == null && cleanup != null) rethrow(cleanup);
        }
        report.addProperty("inventoryCompleteNbtAndSelectedSlotRestored", true);
        report.addProperty("originalCapabilityIdentityRestorationClaimed", false);
        report.addProperty("autoSortRuleRestored", true);
        report.addProperty("observerUnregisteredAndLocalReferencesCleared", true);
        report.addProperty("classificationPredicateIdentityAndOrderRestored", true);
        report.addProperty("deliveryCapabilitiesExplicitlyMaterializedByDiagnostic", true);
        report.addProperty("totalNativeStackConstructionCountClaimed", false);
        report.addProperty("sorterGunPrepareObtainEventsAndCommandAllocationClaimed", false);
        report.addProperty("status", "PASS");
        return report;
    }

    private static JsonObject runCase(String name, FPSMCore core, CSDeathMatchMap template,
                                      ServerPlayer player, Baseline baseline) {
        JsonObject evidence = new JsonObject();
        evidence.addProperty("name", name);
        RuntimeException rollback = new IllegalStateException("q72 scoped rollback " + name);
        RuntimeException checkerRuntime = new IllegalStateException("q72 checker " + name);
        Error checkerError = new AssertionError("q72 checker error");
        RuntimeException cleanupFailure = name.equals("cleanup-same") ? checkerRuntime
                : new IllegalArgumentException("q72 delivery cleanup");
        RuntimeItemTemplates[] owner = new RuntimeItemTemplates[1];
        CSDeathMatchMap[] candidate = new CSDeathMatchMap[1];
        List<ServerTeam> teams = new ArrayList<>();
        List<PlayerTeam> scoreboard = new ArrayList<>();
        List<ItemStack> borrowed = new ArrayList<>();
        List<ItemStack> raw = new ArrayList<>();
        int[] initializations = {0};
        int[] checks = {0};
        Throwable primary = null;
        try (NativeFixture fixture = new NativeFixture()) {
            try {
                try {
                    MapConstructionScope.construct(() -> {
                        owner[0] = MapConstructionScope.acquire(() -> new RuntimeItemTemplates(4), RuntimeItemTemplates::close);
                        String uniqueName = "q72_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                        require(core.getAllMaps().values().stream().flatMap(List::stream)
                                .noneMatch(map -> map.getMapName().equals(uniqueName)), "Kits candidate name collision");
                        candidate[0] = CSDeathMatchMap.createConfigured(template.getServerLevel(), uniqueName,
                                new AreaData(template.getMapArea().pos1(), template.getMapArea().pos2()),
                                MapInitialConfiguration.capture(template.configToJson().deepCopy()));
                        teams.addAll(candidate[0].getMapTeams().getTeamsWithSpectator());
                        require(teams.size() == 3, "Kits candidate must have three teams");
                        teams.forEach(team -> scoreboard.add(team.getPlayerTeam()));
                        require(candidate[0].configToJson().equals(template.configToJson()), "Candidate fixed CFG changed");
                        require(core.getAllMaps().values().stream().flatMap(List::stream)
                                .noneMatch(map -> map == candidate[0]), "Kits candidate was published");
                        borrowed.add(new ItemStack(Items.STONE, 3));
                        borrowed.add(ItemStack.EMPTY);
                        borrowed.add(new ItemStack(Items.DIRT, 2));
                        borrowed.add(new ItemStack(Items.IRON_HELMET));
                        List<RuntimeItemTemplates.Template> handles = new ArrayList<>();
                        for (ItemStack source : borrowed) handles.add(owner[0].capture(source, stack -> {
                            initializations[0]++;
                            raw.add(stack);
                        }, () -> false));
                        owner[0].seal();
                        RuntimeKitTemplates kits = new RuntimeKitTemplates(owner[0], List.of(handles.get(0), handles.get(1),
                                handles.get(2), handles.get(1), handles.get(0), handles.get(3)));
                        require(kits.templates().size() == 6 && kits.templates().get(0) == kits.templates().get(4)
                                && kits.templates().get(1) == kits.templates().get(3), "Kit handle order/duplicates changed");
                        JsonArray expected = new JsonArray();
                        for (int index : new int[]{0, 1, 2, 1, 0, 3}) expected.add(RuntimeItemStackCodec.CODEC
                                .encodeStart(JsonOps.INSTANCE, borrowed.get(index)).getOrThrow(false,
                                        message -> { throw new IllegalStateException(message); }).deepCopy());
                        require(kits.toJson().equals(expected), "Complete ordered codec content changed");
                        evidence.add("fixedKitContents", expected.deepCopy());
                        StartKitsCapability capability = candidate[0].getCT().getCapabilityMap()
                                .get(StartKitsCapability.class).orElseThrow();
                        capability.useRuntimeKits(kits);
                        require(capability.runtimeKits().orElseThrow() == kits, "Actual capability did not adopt kits");
                        require(candidate[0].getCT().players.put(player.getUUID(), new PlayerData(player, false)) == null,
                                "Candidate ct already contained the player");
                        player.getInventory().clearContent();
                        boolean closed = name.equals("owner-closed") || name.equals("capability-destroyed");
                        ItemStack sentinel = closed ? new ItemStack(Items.GOLD_INGOT, 7) : ItemStack.EMPTY;
                        if (closed) player.getInventory().setItem(0, sentinel);
                        if (name.equals("owner-closed")) owner[0].close();
                        if (name.equals("capability-destroyed")) capability.destroy();
                        fixture.begin();
                        Throwable observed = null;
                        try {
                            candidate[0].giveAllPlayersKits(type -> {
                                checks[0]++;
                                require(fixture.deliveries.size() == checks[0], "Checker has no exact classifier input");
                                ItemStack delivery = fixture.deliveries.get(checks[0] - 1);
                                require(!fixture.invalidated.contains(delivery), "Delivery invalidated before checker");
                                Item expectedItem = switch (checks[0]) {
                                    case 1, 3 -> Items.STONE;
                                    case 2 -> Items.DIRT;
                                    case 4 -> Items.IRON_HELMET;
                                    default -> throw new IllegalStateException("Extra checker call");
                                };
                                int expectedCount = checks[0] == 2 ? 2 : checks[0] == 4 ? 1 : 3;
                                require(delivery.getItem() == expectedItem && delivery.getCount() == expectedCount,
                                        "Exact classifier input content/order differs");
                                require(raw.stream().noneMatch(stack -> stack == delivery)
                                        && borrowed.stream().noneMatch(stack -> stack == delivery)
                                        && fixture.deliveries.subList(0, checks[0] - 1).stream().noneMatch(stack -> stack == delivery),
                                        "Delivery reused a raw/borrowed/previous delivery identity");
                                if (name.startsWith("cleanup-")) fixture.failOn(delivery, cleanupFailure);
                                if (name.equals("checker-error")) throw checkerError;
                                if (name.equals("checker-runtime") || name.startsWith("cleanup-")) throw checkerRuntime;
                                return name.equals("accept");
                            });
                        } catch (RuntimeException | Error failure) { observed = failure; }
                        finally { fixture.stopFailureInjection(); }
                        if (closed) {
                            require(observed instanceof RuntimeItemException
                                    && observed.getMessage().equals("editor:runtime_items/closed"), "Missing closed rejection");
                            require(checks[0] == 0 && fixture.attachments.isEmpty()
                                    && player.getInventory().getItem(0) == sentinel && sentinel.getCount() == 7,
                                    "Closed kits cleared sentinel or allocated delivery");
                        } else if (name.equals("accept") || name.equals("filter")) {
                            if (observed != null) rethrow(observed);
                            require(checks[0] == 4, "Nonempty checker count differs from four");
                            require(fixture.invalidated.size() == (name.equals("accept") ? 6 : 10),
                                    "Unexpected observation/local delivery invalidation count");
                            if (name.equals("accept")) {
                                require(fixture.deliveries.stream().noneMatch(fixture.invalidated::contains),
                                        "Transferred delivery was invalidated by BO");
                                require(count(player, Items.STONE) == 6 && count(player, Items.DIRT) == 2
                                        && player.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET)
                                        && player.getItemBySlot(EquipmentSlot.HEAD).getCount() == 1,
                                        "Real BO inventory/helmet delivery differs");
                            } else {
                                require(player.getInventory().isEmpty() && fixture.attachments.size() == 10
                                        && fixture.attachments.stream().allMatch(fixture.invalidated::contains),
                                        "Filtered local copies survived or player received items");
                            }
                        } else {
                            Throwable expectedFailure = name.equals("checker-error") ? checkerError : checkerRuntime;
                            require(observed == expectedFailure, "BO changed checker failure identity");
                            require(checks[0] == 1 && fixture.attachments.size() == 2 && fixture.invalidated.size() == 2
                                    && fixture.attachments.stream().allMatch(fixture.invalidated::contains),
                                    "Failing checker did not clean observation and untransferred delivery");
                            Throwable[] suppressed = observed.getSuppressed();
                            require(name.equals("cleanup-suppressed") ? suppressed.length == 1 && suppressed[0] == cleanupFailure
                                    : suppressed.length == 0, "Cleanup failure suppression identity differs");
                            require(player.getInventory().isEmpty(), "Failing checker changed player inventory");
                        }
                        require(initializations[0] == 4 && owner[0].size() == (name.equals("owner-closed") ? 0 : 4),
                                "Consumption captured additional templates");
                        require(borrowed.stream().noneMatch(fixture.allInvalidated::contains), "Borrowed stack invalidated");
                        if (!name.equals("owner-closed")) require(raw.stream().noneMatch(fixture.allInvalidated::contains),
                                "Raw template invalidated before rollback");
                        evidence.addProperty("captureInitializations", initializations[0]);
                        evidence.addProperty("checkerCalls", checks[0]);
                        Set<ItemStack> direct = Collections.newSetFromMap(new IdentityHashMap<>());
                        direct.addAll(fixture.invalidated);
                        direct.addAll(fixture.deliveries);
                        require(direct.size() == (closed ? 0 : name.equals("accept") || name.equals("filter") ? 10 : 2),
                                "Direct observation/delivery identity count differs");
                        List<ItemStack> additional = fixture.attachments.stream().filter(stack -> !direct.contains(stack)).toList();
                        Set<ItemStack> inventory = Collections.newSetFromMap(new IdentityHashMap<>());
                        inventory.addAll(player.getInventory().items);
                        inventory.addAll(player.getInventory().armor);
                        inventory.addAll(player.getInventory().offhand);
                        require(additional.isEmpty() || name.equals("accept") && additional.stream().allMatch(inventory::contains),
                                "Unexpected capability attachment outside direct stacks and current inventory");
                        evidence.addProperty("observedDirectStacks", direct.size());
                        evidence.addProperty("consumptionCapabilityAttachments", fixture.attachments.size());
                        evidence.addProperty("additionalCurrentInventoryAttachments", additional.size());
                        evidence.addProperty("consumptionInvalidatedStacks", fixture.invalidated.size());
                        evidence.addProperty("distinctDeliveryIdentities", fixture.deliveries.size());
                        evidence.addProperty("ownerSizeBeforeRollback", owner[0].size());
                        evidence.add("consumerFailure", failureJson(observed));
                        throw rollback;
                    });
                    throw new IllegalStateException("Kits scope unexpectedly returned");
                } catch (RuntimeException | Error failure) {
                    if (failure != rollback) throw failure;
                    require(failure.getSuppressed().length == 0, "Production rollback encountered cleanup failures");
                }
                require(!MapConstructionScope.isConstructing() && candidate[0] != null
                        && candidate[0].getCapabilityMap().isClosed() && candidate[0].getCapabilityMap().values().isEmpty(),
                        "Production rollback left map container open");
                for (int i = 0; i < teams.size(); i++) require(teams.get(i).getCapabilityMap().isClosed()
                        && teams.get(i).getCapabilityMap().values().isEmpty()
                        && core.getServer().getScoreboard().getPlayerTeam(scoreboard.get(i).getName()) == null,
                        "Production rollback left team/scoreboard resource");
                require(owner[0].size() == 0 && raw.stream().allMatch(fixture.allInvalidated::contains),
                        "Production rollback did not release raw templates");
                try { owner[0].requireAvailable(); throw new IllegalStateException("Owner remained available"); }
                catch (RuntimeItemException failure) {
                    require(failure.getMessage().equals("editor:runtime_items/closed"), "Wrong retired owner code");
                }
                baseline.verify(core, template, player);
                evidence.addProperty("scopeRollbackMapTeamsScoreboardAndOwnerVerified", true);
                evidence.addProperty("baselinePreserved", true);
                evidence.addProperty("diagnosticFallbackCleanupPerformed", false);
                evidence.addProperty("status", "PASS");
                return evidence;
            } catch (RuntimeException | Error failure) {
                primary = failure;
                throw failure;
            } finally {
                fixture.stopFailureInjection();
                Throwable cleanup = primary;
                for (ItemStack source : borrowed) {
                    if (source == ItemStack.EMPTY) continue;
                    try { source.invalidateCaps(); }
                    catch (RuntimeException | Error failure) { cleanup = combine(cleanup, failure); }
                }
                if (primary == null && cleanup != null) rethrow(cleanup);
            }
        } finally {
            // Drop diagnostic references; production scope alone owns candidate cleanup.
            owner[0] = null;
            candidate[0] = null;
            teams.clear(); scoreboard.clear(); borrowed.clear(); raw.clear();
        }
    }

    private static int count(ServerPlayer player, Item item) {
        return player.getInventory().items.stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    private static JsonObject failureJson(Throwable failure) {
        JsonObject value = new JsonObject();
        value.addProperty("present", failure != null);
        if (failure != null) {
            value.addProperty("class", failure.getClass().getName());
            if (failure instanceof RuntimeItemException runtime) value.addProperty("code", runtime.problem().code().toString());
            JsonArray suppressed = new JsonArray();
            for (Throwable secondary : failure.getSuppressed()) suppressed.add(secondary.getClass().getName());
            value.add("suppressedClasses", suppressed);
        }
        return value;
    }

    private static Throwable combine(Throwable primary, Throwable secondary) {
        if (primary == null) return secondary;
        if (primary != secondary) primary.addSuppressed(secondary);
        return primary;
    }

    private static void rethrow(Throwable failure) {
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
        throw new IllegalStateException(failure);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    /** Same empty Forge serialization as the real RuntimeKitTemplates native fixture. */
    private static final class NativeFixture implements AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private final List<ItemStack> attachments = new ArrayList<>();
        private final List<ItemStack> deliveries = new ArrayList<>();
        private final Set<ItemStack> invalidated = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<ItemStack> allInvalidated = Collections.newSetFromMap(new IdentityHashMap<>());
        private boolean consuming;
        private volatile boolean closed;
        private final List<Predicate<ItemStack>> originalPredicates = List.copyOf(FPSMUtil.MAIN_WEAPON_PREDICATE);
        private final Predicate<ItemStack> classifierObserver = stack -> {
            if (!closed && consuming && Thread.currentThread() == owner) {
                deliveries.add(stack);
                stack.getCapability(ForgeCapabilities.ITEM_HANDLER);
            }
            return false;
        };
        private ItemStack failStack;
        private RuntimeException cleanupFailure;
        private final Consumer<AttachCapabilitiesEvent<ItemStack>> attachment = event -> {
            if (closed || Thread.currentThread() != owner) return;
            ItemStack stack = event.getObject();
            if (consuming) attachments.add(stack);
            event.addCapability(Objects.requireNonNull(ResourceLocation.tryBuild("fpsmatch", "q72_runtime_kits_host_probe")),
                    new ICapabilitySerializable<CompoundTag>() {
                        @Override public <T> LazyOptional<T> getCapability(Capability<T> capability, Direction side) {
                            return LazyOptional.empty();
                        }
                        @Override public CompoundTag serializeNBT() { return new CompoundTag(); }
                        @Override public void deserializeNBT(CompoundTag tag) { }
                    });
            event.addListener(() -> {
                if (closed) return;
                require(Thread.currentThread() == owner, "Diagnostic stack invalidated on wrong thread");
                allInvalidated.add(stack);
                if (consuming) require(invalidated.add(stack), "Stack invalidated twice during consumption");
                if (stack == failStack) throw cleanupFailure;
            });
        };
        NativeFixture() {
            MinecraftForge.EVENT_BUS.addGenericListener(ItemStack.class, attachment);
            try { FPSMUtil.MAIN_WEAPON_PREDICATE.add(0, classifierObserver); }
            catch (RuntimeException | Error failure) {
                closed = true;
                try { MinecraftForge.EVENT_BUS.unregister(attachment); }
                catch (RuntimeException | Error cleanup) { combine(failure, cleanup); }
                throw failure;
            }
        }
        void begin() { attachments.clear(); invalidated.clear(); consuming = true; }
        void failOn(ItemStack stack, RuntimeException failure) { failStack = stack; cleanupFailure = failure; }
        void stopFailureInjection() { consuming = false; failStack = null; cleanupFailure = null; }
        @Override public void close() {
            closed = true;
            Throwable failure = null;
            stopFailureInjection();
            try { MinecraftForge.EVENT_BUS.unregister(attachment); }
            catch (RuntimeException | Error thrown) { failure = thrown; }
            try {
                require(FPSMUtil.MAIN_WEAPON_PREDICATE.removeIf(predicate -> predicate == classifierObserver),
                        "Classifier observer disappeared before unregister");
                require(FPSMUtil.MAIN_WEAPON_PREDICATE.size() == originalPredicates.size(),
                        "Classifier predicates changed externally");
                for (int i = 0; i < originalPredicates.size(); i++) require(
                        FPSMUtil.MAIN_WEAPON_PREDICATE.get(i) == originalPredicates.get(i),
                        "Classifier predicate identity/order changed externally");
            } catch (RuntimeException | Error thrown) { failure = combine(failure, thrown); }
            finally { attachments.clear(); deliveries.clear(); invalidated.clear(); allInvalidated.clear(); }
            if (failure != null) rethrow(failure);
        }
    }

    private static final class Baseline {
        private final Map<String, List<BaseMap>> maps = new LinkedHashMap<>();
        private final Map<String, PlayerTeam> scoreboard = new LinkedHashMap<>();
        private final Map<String, Set<String>> members = new LinkedHashMap<>();
        private final Map<ServerTeam, Map<UUID, PlayerData>> players = new IdentityHashMap<>();
        private final List<ServerTeam> teams;
        private final BaseMap playerMap;
        private final Object configuration;
        Baseline(FPSMCore core, CSDeathMatchMap template, ServerPlayer player) {
            core.getAllMaps().forEach((key, value) -> maps.put(key, List.copyOf(value)));
            require(maps.values().stream().mapToInt(List::size).sum() == 1
                    && maps.values().stream().flatMap(List::stream).anyMatch(map -> map == template),
                    "Kits probe requires the single original map baseline");
            teams = List.copyOf(template.getMapTeams().getTeamsWithSpectator());
            for (ServerTeam team : teams) players.put(team, new HashMap<>(team.players));
            for (PlayerTeam team : core.getServer().getScoreboard().getPlayerTeams()) {
                scoreboard.put(team.getName(), team);
                members.put(team.getName(), Set.copyOf(team.getPlayers()));
            }
            playerMap = core.getMapByPlayerWithSpec(player).orElse(null);
            configuration = template.configToJson().deepCopy();
        }
        void verify(FPSMCore core, CSDeathMatchMap template, ServerPlayer player) {
            require(core.getAllMaps().equals(maps) && template.configToJson().equals(configuration)
                    && core.getMapByPlayerWithSpec(player).orElse(null) == playerMap,
                    "Original map registry/configuration/player ownership changed");
            require(template.getMapTeams().getTeamsWithSpectator().equals(teams)
                    && !template.getCapabilityMap().isClosed(), "Original map graph changed");
            for (ServerTeam team : teams) require(!team.getCapabilityMap().isClosed()
                    && team.players.equals(players.get(team)), "Original team state changed");
            require(new HashSet<>(core.getServer().getScoreboard().getTeamNames()).equals(scoreboard.keySet()),
                    "Original scoreboard team set changed");
            scoreboard.forEach((name, team) -> require(core.getServer().getScoreboard().getPlayerTeam(name) == team
                    && new HashSet<>(team.getPlayers()).equals(members.get(name)), "Original scoreboard object/membership changed"));
        }
    }
}
