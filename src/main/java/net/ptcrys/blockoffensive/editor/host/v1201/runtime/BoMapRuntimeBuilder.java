package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.runtime.BoMapRuntimeEncoding;
import net.ptcrys.blockoffensive.editor.settings.BoSettingSchema;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.blockoffensive.map.CSGameMap;
import net.ptcrys.blockoffensive.map.CSMap;
import net.ptcrys.blockoffensive.map.shop.ItemType;
import net.ptcrys.blockoffensive.map.team.capability.ColoredPlayerCapability;
import net.ptcrys.fpsmatch.common.capability.map.DemolitionModeCapability;
import net.ptcrys.fpsmatch.common.capability.map.GameEndTeleportCapability;
import net.ptcrys.fpsmatch.common.capability.team.CompensationCapability;
import net.ptcrys.fpsmatch.common.capability.team.PauseCapability;
import net.ptcrys.fpsmatch.common.capability.team.ShopCapability;
import net.ptcrys.fpsmatch.common.capability.team.SpawnPointCapability;
import net.ptcrys.fpsmatch.common.capability.team.StartKitsCapability;
import net.ptcrys.fpsmatch.common.capability.team.TeamSwitchRestrictionCapability;
import net.ptcrys.fpsmatch.common.shop.functional.ReturnGoodsModule;
import net.ptcrys.fpsmatch.core.capability.CapabilityMap;
import net.ptcrys.fpsmatch.core.capability.FPSMCapability;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.data.Setting;
import net.ptcrys.fpsmatch.core.data.SpawnPointData;
import net.ptcrys.fpsmatch.core.map.MapConstructionScope;
import net.ptcrys.fpsmatch.core.map.MapInitialConfiguration;
import net.ptcrys.fpsmatch.core.persistence.RuntimeItemStackCodec;
import net.ptcrys.fpsmatch.core.shop.functional.ListenerModule;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeChangeItemModule;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeItemTemplates;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeKitTemplates;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeShop;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeShopSlot;
import net.ptcrys.fpsmatch.core.shop.slot.ShopSlot;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.codec.JsonContractException;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapBuild;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.world.MinecraftWorldBindings.ConfirmedTarget;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.util.FPSMUtil;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/** Shared complete native construction; mode is selected only by the registered typed factory. */
final class BoMapRuntimeBuilder {

    private static final int LIMIT = 8192;
    private static final List<String> TEAM_NAMES = List.of("ct", "t", "spectator");

    private BoMapRuntimeBuilder() {}

    static NativeMapBuild construct(BoMapRuntimeEncoding input, ConfirmedTarget target,
                                    String name, BooleanSupplier cancelled, boolean cs) {
        checkpoint(cancelled);
        Plan plan = Plan.parse(input, cs);
        checkpoint(cancelled);
        ServerLevel level = target.level(input.dimension());
        Map<String, List<SpawnPointData>> spawns = new LinkedHashMap<>();
        for (String team : TEAM_NAMES) {
            ArrayList<SpawnPointData> points = new ArrayList<>();
            for (Point point : plan.teams.get(team).spawns) points.add(point.resolve(target));
            spawns.put(team, List.copyOf(points));
        }
        SpawnPointData ending = plan.ending == null ? null : plan.ending.resolve(target);
        checkpoint(cancelled);
        // One early scope entry owns both roots and templates, after every consumer on rollback.
        NativeState state = MapConstructionScope.acquire(NativeState::new, NativeState::close);
        MapInitialConfiguration configuration = MapInitialConfiguration.capture(plan.config);
        CSMap map = cs ? CSGameMap.createConfigured(level, name, plan.area, configuration) : CSDeathMatchMap.createConfigured(level, name, plan.area, configuration);
        Verification verification = new Verification(map, level, name, plan, state, spawns, ending);
        verification.captureGraph(); // Unsupported original capabilities precede every item capture.
        checkpoint(cancelled);
        verification.endingCapability.setPoint(ending);
        if (cs) {
            verification.demolition.setDemolitionTeam(verification.teams.get(plan.demolitionTeam).team);
            verification.demolition.getBombAreaData().addAll(plan.bombAreas);
        }
        for (String team : TEAM_NAMES) verification.teams.get(team).spawn.setAllSpawnPointData(spawns.get(team));
        if (plan.returnGoods) state.roots.put("returnGoods", new ReturnGoodsModule());
        for (var entry : plan.changes.entrySet()) {
            checkpoint(cancelled);
            Change change = entry.getValue();
            Captured first = capture(state, change.defaultItem, false, cancelled, change.path + "/defaultItem");
            Captured second = capture(state, change.changedItem, false, cancelled, change.path + "/changedItem");
            RuntimeChangeItemModule module = new RuntimeChangeItemModule(first.template, change.defaultCost,
                    second.template, change.changedCost, entry.getKey());
            state.roots.put(entry.getKey(), module);
            verification.changes.put(entry.getKey(), new BuiltChange(change, module, first, second));
        }
        verification.roots = Map.copyOf(state.roots);
        for (String teamName : List.of("ct", "t")) {
            checkpoint(cancelled);
            TeamPlan teamPlan = plan.teams.get(teamName);
            TeamView team = verification.teams.get(teamName);
            ArrayList<Captured> kits = new ArrayList<>();
            for (int i = 0; i < teamPlan.kits.size(); i++) {
                kits.add(capture(state, teamPlan.kits.get(i), true, cancelled,
                        "teams/" + teamName + "/StartKitsCapability/" + i));
            }
            RuntimeKitTemplates runtimeKits = new RuntimeKitTemplates(state.owner,
                    kits.stream().map(Captured::template).toList());
            team.kits.useRuntimeKits(runtimeKits);
            EnumMap<ItemType, List<ShopSlot>> defaults = new EnumMap<>(ItemType.class);
            EnumMap<ItemType, List<BuiltSlot>> expected = new EnumMap<>(ItemType.class);
            for (ItemType category : ItemType.values()) {
                ArrayList<ShopSlot> slots = new ArrayList<>();
                ArrayList<BuiltSlot> built = new ArrayList<>();
                List<SlotPlan> offered = teamPlan.shop.slots.get(category);
                for (int i = 0; i < offered.size(); i++) {
                    checkpoint(cancelled);
                    SlotPlan slotPlan = offered.get(i);
                    Captured item = capture(state, slotPlan.item, true, cancelled, slotPlan.path + "/ItemStack");
                    RuntimeShopSlot slot = new RuntimeShopSlot(item.template, slotPlan.cost,
                            slotPlan.maximum, slotPlan.group);
                    slot.setIndex(i);
                    ArrayList<ListenerModule> listeners = new ArrayList<>();
                    for (String listener : slotPlan.listeners) {
                        ListenerModule actual = state.roots.get(listener);
                        slot.addListener(actual);
                        listeners.add(actual);
                    }
                    // Independent semantic projection, without consulting actual dispatch order.
                    listeners.sort(Comparator.comparingInt(BoMapRuntimeBuilder::priority).reversed());
                    slot.freezeDefinition();
                    slots.add(slot);
                    built.add(new BuiltSlot(slotPlan, item, List.copyOf(listeners)));
                }
                defaults.put(category, List.copyOf(slots));
                expected.put(category, List.copyOf(built));
            }
            RuntimeShop<ItemType> shop = MapConstructionScope.acquire(() -> new RuntimeShop<>(ItemType.class,
                    teamName, defaults, teamPlan.shop.money, teamPlan.shop.areas, state.owner), RuntimeShop::close);
            team.shop.useRuntimeShop("cs", shop);
            verification.shops.put(teamName, new BuiltShop(shop, runtimeKits, List.copyOf(kits), expected));
        }
        checkpoint(cancelled);
        verification.verify();
        state.owner.seal();
        return new NativeMapBuild(map, state::close, verification::verify, verification::requireRetirementReady);
    }

    private static int priority(ListenerModule listener) {
        return listener instanceof ReturnGoodsModule ? 5 : 1;
    }

    private static Captured capture(NativeState state, JsonObject input, boolean fix,
                                    BooleanSupplier cancelled, String path) {
        checkpoint(cancelled);
        ItemStack borrowed = full(RuntimeItemStackCodec.CODEC.parse(JsonOps.INSTANCE, input.deepCopy()), path);
        Throwable primary = null;
        try {
            // Prepared JSON must still survive the actual decoder without an optional/partial loss.
            ExactJson.FrozenJson decoded = input.has("fpsmatch:item_format") || input.has("nbt") ? encode(borrowed, path) : ExactJson.freeze(full(ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, borrowed), path));
            require(ExactJson.freeze(input).equals(decoded), "invalid_result", path);
            ExactJson.FrozenJson[] expected = new ExactJson.FrozenJson[1];
            RuntimeItemTemplates.Template template = state.owner.capture(borrowed, stack -> {
                if (fix) FPSMUtil.fixGunItem(stack);
                // Fix once, then freeze expectation before publishing a template handle.
                expected[0] = encode(stack, path);
            }, cancelled);
            require(expected[0] != null, "invalid_result", path);
            Captured result = new Captured(template, expected[0], path);
            state.items.add(result);
            checkpoint(cancelled);
            return result;
        } catch (RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            if (borrowed != ItemStack.EMPTY) {
                try {
                    borrowed.invalidateCaps();
                } catch (RuntimeException | Error cleanup) {
                    if (primary == null) throw cleanup;
                    if (primary != cleanup) primary.addSuppressed(cleanup);
                }
            }
        }
    }

    private static ExactJson.FrozenJson encode(ItemStack stack, String path) {
        return ExactJson.freeze(full(RuntimeItemStackCodec.CODEC.encodeStart(JsonOps.INSTANCE, stack), path));
    }

    private static <T> T full(DataResult<T> result, String path) {
        if (result.error().isPresent()) throw failure("invalid_input", path);
        return result.result().orElseThrow(() -> failure("invalid_input", path));
    }

    private static final class NativeState {

        final RuntimeItemTemplates owner = new RuntimeItemTemplates(LIMIT);
        final Map<String, ListenerModule> roots = new TreeMap<>();
        final List<Captured> items = new ArrayList<>();
        boolean closed;

        void close() {
            if (closed) return;
            closed = true;
            roots.clear();
            items.clear();
            owner.close();
        }
    }

    private record Captured(RuntimeItemTemplates.Template template, ExactJson.FrozenJson expected, String path) {}

    private record BuiltChange(Change plan, RuntimeChangeItemModule module, Captured first, Captured second) {}

    private record BuiltSlot(SlotPlan plan, Captured item, List<ListenerModule> dispatch) {}

    private record BuiltShop(RuntimeShop<ItemType> shop, RuntimeKitTemplates kits,
                             List<Captured> items, EnumMap<ItemType, List<BuiltSlot>> slots) {}

    private record SettingView(Setting<?> setting, Object value) {}

    private static final class TeamView {

        final ServerTeam team;
        final PlayerTeam scoreboardTeam;
        final CapabilityMap<?, ?> capabilities;
        final List<? extends FPSMCapability<?>> members;
        final SpawnPointCapability spawn;
        final ShopCapability shop;
        final StartKitsCapability kits;

        TeamView(ServerTeam team, boolean spectator, boolean cs) {
            this.team = team;
            scoreboardTeam = team.getPlayerTeam();
            capabilities = team.getCapabilityMap();
            members = List.copyOf(capabilities.values());
            Set<Class<?>> supported = spectator ? Set.of(SpawnPointCapability.class) : cs ? Set.of(SpawnPointCapability.class, ShopCapability.class, StartKitsCapability.class,
                    PauseCapability.class, CompensationCapability.class,
                    TeamSwitchRestrictionCapability.class, ColoredPlayerCapability.class) : Set.of(SpawnPointCapability.class, ShopCapability.class, StartKitsCapability.class);
            requireClasses(capabilities, supported, "teams/" + team.name);
            spawn = team.getCapabilityMap().get(SpawnPointCapability.class).orElseThrow();
            shop = spectator ? null : team.getCapabilityMap().get(ShopCapability.class).orElseThrow();
            kits = spectator ? null : team.getCapabilityMap().get(StartKitsCapability.class).orElseThrow();
        }
    }

    /** This object retains concrete native objects and frozen expectations, never a target or probe. */
    private static final class Verification {

        final CSMap map;
        final ServerLevel level;
        final String name;
        final Plan plan;
        final NativeState state;
        final Scoreboard scoreboard;
        final Map<String, List<SpawnPointData>> spawns;
        final SpawnPointData ending;
        final Map<String, TeamView> teams = new LinkedHashMap<>();
        final Map<String, BuiltChange> changes = new TreeMap<>();
        final Map<String, BuiltShop> shops = new LinkedHashMap<>();
        final Map<String, SettingView> settings = new HashMap<>();
        Map<String, ListenerModule> roots;
        CapabilityMap<?, ?> mapCapabilities;
        List<? extends FPSMCapability<?>> mapMembers;
        GameEndTeleportCapability endingCapability;
        DemolitionModeCapability demolition;

        Verification(CSMap map, ServerLevel level, String name, Plan plan, NativeState state,
                     Map<String, List<SpawnPointData>> spawns, SpawnPointData ending) {
            this.map = map;
            this.level = level;
            this.name = name;
            this.plan = plan;
            this.state = state;
            this.spawns = Map.copyOf(spawns);
            this.ending = ending;
            scoreboard = level.getScoreboard();
        }

        void captureGraph() {
            mapCapabilities = map.getCapabilityMap();
            requireClasses(mapCapabilities, plan.cs ? Set.of(GameEndTeleportCapability.class, DemolitionModeCapability.class) : Set.of(GameEndTeleportCapability.class), "capabilities");
            if (plan.cs) demolition = map.getCapabilityMap().get(DemolitionModeCapability.class).orElseThrow();
            mapMembers = List.copyOf(mapCapabilities.values());
            endingCapability = map.getCapabilityMap().get(GameEndTeleportCapability.class).orElseThrow();
            require(new HashSet<>(map.getMapTeams().getAllTeamsName()).equals(Set.copyOf(TEAM_NAMES)),
                    "unsupported", "teams");
            for (String name : TEAM_NAMES) {
                ServerTeam team = map.getMapTeams().getTeamByName(name).orElseThrow();
                require(team.getClass() == ServerTeam.class, "unsupported", "teams/" + name);
                teams.put(name, new TeamView(team, name.equals("spectator"), plan.cs));
            }
            for (Setting<?> setting : map.settings()) {
                String key = setting.getConfigName();
                require(plan.settingKeys.contains(key) && !settings.containsKey(key), "invalid_result", "config/" + key);
                Object value = full(setting.codec().parse(JsonOps.INSTANCE, plan.config.get(key).deepCopy()), "config/" + key);
                settings.put(key, new SettingView(setting, value));
            }
            require(settings.keySet().equals(plan.settingKeys), "invalid_result", "config");
        }

        void requireRetirementReady() {
            state.owner.requireAvailable();
            for (BuiltShop shop : shops.values()) shop.shop.requireRetirementReady();
        }

        void verify() {
            // All native codecs/copies/invalidation hooks finish before the final pure graph checks.
            ArrayList<ExactJson.FrozenJson> observed = new ArrayList<>(state.items.size());
            for (Captured item : state.items) {
                JsonArray encoded = new RuntimeKitTemplates(state.owner, List.of(item.template)).toJson();
                require(encoded.size() == 1, "invalid_result", item.path);
                observed.add(ExactJson.freeze(encoded.get(0)));
            }
            for (int i = 0; i < observed.size(); i++) {
                Captured item = state.items.get(i);
                require(item.expected.equals(observed.get(i)), "invalid_result", item.path);
            }
            verifyGraph();
        }

        void verifyGraph() {
            require(!state.closed && state.owner.size() == plan.templates && state.items.size() == plan.templates,
                    "invalid_result", "items");
            require(map.getClass() == (plan.cs ? CSGameMap.class : CSDeathMatchMap.class) && map.getServerLevel() == level && name.equals(map.getMapName()) && !map.hasRuntimeOwnership(), "invalid_result", "map");
            requireArea(map.getMapArea(), plan.area, "mapArea");
            require(map.getCapabilityMap() == mapCapabilities, "invalid_result", "capabilities");
            requireMembers(mapCapabilities, map, mapMembers, "capabilities");
            // Resolved points are exact immutable base objects; reject replacements before any
            // virtual equals/getter on an externally supplied point can run in this final phase.
            require(endingCapability.getPoint() == ending, "invalid_result", "GameEndTeleportCapability");
            if (plan.cs) {
                require(demolition.getDemolitionTeam().equals(teams.get(plan.demolitionTeam).team.getFixedName()),
                        "invalid_result", "DemolitionModeCapability/blastTeam");
                List<AreaData> areas = demolition.getBombAreaData();
                require(areas.size() == plan.bombAreas.size(), "invalid_result", "DemolitionModeCapability/bombAreas");
                for (int i = 0; i < areas.size(); i++)
                    requireArea(areas.get(i), plan.bombAreas.get(i), "DemolitionModeCapability/bombAreas/" + i);
            }
            HashSet<String> keys = new HashSet<>();
            for (Setting<?> setting : map.settings()) {
                String key = setting.getConfigName();
                SettingView expected = settings.get(key);
                require(keys.add(key) && expected != null && setting == expected.setting,
                        "invalid_result", "config/" + key);
                Object actual = setting.get();
                require(actual != null && actual.getClass() == expected.value.getClass() && expected.value.equals(actual), "invalid_result", "config/" + key);
            }
            require(keys.equals(plan.settingKeys), "invalid_result", "config");
            require(new HashSet<>(map.getMapTeams().getAllTeamsName()).equals(Set.copyOf(TEAM_NAMES)) && map.getMapTeams().getTeamsWithSpectator().size() == 3, "invalid_result", "teams");
            require(state.roots.size() == roots.size() && state.roots.keySet().equals(plan.required),
                    "invalid_result", "listenerDefinitions");
            for (var entry : roots.entrySet()) {
                require(state.roots.get(entry.getKey()) == entry.getValue(), "invalid_result", "listenerDefinitions/" + entry.getKey());
            }
            if (plan.returnGoods) {
                ListenerModule root = state.roots.get("returnGoods");
                require(root != null && root.getClass() == ReturnGoodsModule.class && root.getName().equals("returnGoods") && root.getPriority() == 5,
                        "invalid_result", "listenerDefinitions/returnGoods");
            }
            for (var entry : changes.entrySet()) {
                BuiltChange built = entry.getValue();
                RuntimeChangeItemModule actual = built.module;
                require(state.roots.get(entry.getKey()) == actual && entry.getKey().equals(actual.getName()) && actual.getPriority() == 1 && actual.defaultCost() == built.plan.defaultCost && actual.changedCost() == built.plan.changedCost && actual.defaultTemplate() == built.first.template && actual.changedTemplate() == built.second.template,
                        "invalid_result", built.plan.path);
            }
            boolean friendlyFire = plan.cs ? (Boolean) settings.get("allowFriendlyFire").value : !(Boolean) settings.get("isTDM").value;
            for (String teamName : TEAM_NAMES) {
                TeamView expected = teams.get(teamName);
                ServerTeam team = map.getMapTeams().getTeamByName(teamName).orElseThrow();
                String path = "teams/" + teamName;
                boolean spectator = teamName.equals("spectator");
                require(team == expected.team && team.getMap() == map && team.name.equals(teamName) && team.mapName.equals(name) && team.gameType.equals(plan.cs ? CSGameMap.TYPE : CSDeathMatchMap.TYPE) && team.isSpectator() == spectator && team.getPlayerLimit() == (spectator ? -1 : plan.cs ? (Integer) settings.get(teamName.equals("ct") ? "ctLimit" : "tLimit").value : 16) && team.getPlayers().isEmpty() && team.getPlayerTeam() == expected.scoreboardTeam && scoreboard.getPlayerTeam(team.getFixedName()) == expected.scoreboardTeam && team.getCapabilityMap() == expected.capabilities, "invalid_result", path);
                requireMembers(expected.capabilities, team, expected.members, path);
                List<SpawnPointData> actualSpawns = expected.spawn.getSpawnPointsData();
                List<SpawnPointData> plannedSpawns = spawns.get(teamName);
                require(actualSpawns.size() == plannedSpawns.size(), "invalid_result", path + "/SpawnPointCapability");
                for (int i = 0; i < plannedSpawns.size(); i++) {
                    require(actualSpawns.get(i) == plannedSpawns.get(i), "invalid_result", path + "/SpawnPointCapability/" + i);
                }
                if (spectator) continue;
                require((teamName.equals("ct") ? map.getCT() : map.getT()) == team && team.getPlayerTeam().isAllowFriendlyFire() == friendlyFire && team.getPlayerTeam().getCollisionRule() == (plan.cs ? Team.CollisionRule.ALWAYS : Team.CollisionRule.NEVER) && team.getPlayerTeam().getNameTagVisibility() == (plan.cs && (Boolean) settings.get("hideEnemyNameTag").value ? Team.Visibility.HIDE_FOR_OTHER_TEAMS : Team.Visibility.ALWAYS) && team.getPlayerTeam().getDeathMessageVisibility() == Team.Visibility.NEVER && !team.getPlayerTeam().canSeeFriendlyInvisibles() && team.getPlayerTeam().getColor() == (teamName.equals("ct") ? ChatFormatting.BLUE : ChatFormatting.YELLOW),
                        "invalid_result", path + "/rules");
                if (plan.cs) {
                    require(team.isRoundsEnabled() && team.getCapabilityMap().get(CompensationCapability.class).orElseThrow().getFactor() == 0 && team.getCapabilityMap().get(PauseCapability.class).orElseThrow().getPauseTime() == 0 && !team.getCapabilityMap().get(PauseCapability.class).orElseThrow().needPause() && team.getCapabilityMap().get(TeamSwitchRestrictionCapability.class).orElseThrow()
                            .getUnableToSwitchPlayers().isEmpty() && team.getCapabilityMap().get(ColoredPlayerCapability.class).orElseThrow().snapshot().isEmpty(),
                            "invalid_result", path + "/state");
                }
                var color = team.getColorVec3f();
                require(color != null && color.getClass() == org.joml.Vector3f.class && color.x() == (teamName.equals("ct") ? .25f : 1f) && color.y() == (teamName.equals("ct") ? .55f : .75f) && color.z() == (teamName.equals("ct") ? 1f : .25f), "invalid_result", path + "/color");
                BuiltShop built = shops.get(teamName);
                ShopPlan shopPlan = plan.teams.get(teamName).shop;
                require(expected.kits.runtimeKits().orElse(null) == built.kits && built.kits.templates().equals(built.items.stream().map(Captured::template).toList()),
                        "invalid_result", path + "/StartKitsCapability");
                RuntimeShop<ItemType> shop = built.shop;
                require(expected.shop.runtimeShop().orElse(null) == shop && expected.shop.getShop() == shop && expected.shop.isInitialized() && expected.shop.getShopTypeId().equals("cs") && expected.shop.getStartMoney() == shopPlan.money && shop.getStartMoney() == shopPlan.money && shop.getName().equals(teamName) && shop.enumClass == ItemType.class && shop.getEnums().equals(List.of(ItemType.values())) && shop.getPlayersData().isEmpty(),
                        "invalid_result", path + "/ShopCapability");
                List<AreaData> areas = shop.getAreas();
                require(areas.size() == shopPlan.areas.size(), "invalid_result", path + "/areas");
                for (int i = 0; i < areas.size(); i++) requireArea(areas.get(i), shopPlan.areas.get(i), path + "/areas/" + i);
                var graph = shop.getShopDataByRaw();
                require(graph.keySet().equals(built.slots.keySet()), "invalid_result", path + "/shopData");
                for (ItemType category : ItemType.values()) {
                    List<ShopSlot> slots = graph.get(category);
                    List<BuiltSlot> planned = built.slots.get(category);
                    require(slots != null && slots.size() == planned.size(), "invalid_result", path + "/" + category);
                    for (int i = 0; i < planned.size(); i++) {
                        BuiltSlot slotPlan = planned.get(i);
                        require(slots.get(i) instanceof RuntimeShopSlot, "invalid_result", slotPlan.plan.path);
                        RuntimeShopSlot slot = (RuntimeShopSlot) slots.get(i);
                        require(slot.isDefinitionFrozen() && slot.getIndex() == i && slot.getDefaultCost() == slotPlan.plan.cost && slot.getMaxBuyCount() == slotPlan.plan.maximum && slot.getGroupId() == slotPlan.plan.group && slot.currentTemplate() == slotPlan.item.template,
                                "invalid_result", slotPlan.plan.path);
                        requireReferences(slot.getListenerModules(), slotPlan.dispatch, slotPlan.plan.path + "/listenerModule");
                    }
                }
            }
        }
    }

    private static void requireClasses(CapabilityMap<?, ?> map, Set<Class<?>> expected, String path) {
        HashSet<Class<?>> actual = new HashSet<>();
        for (FPSMCapability<?> capability : map.values()) actual.add(capability.getClass());
        require(actual.equals(expected) && map.values().size() == expected.size(), "unsupported", path);
    }

    private static void requireMembers(CapabilityMap<?, ?> map, Object holder,
                                       List<? extends FPSMCapability<?>> expected, String path) {
        require(!map.isClosed() && map.getHolder() == holder, "invalid_result", path);
        List<? extends FPSMCapability<?>> actual = map.values();
        require(actual.size() == expected.size(), "invalid_result", path);
        for (FPSMCapability<?> capability : expected) {
            require(capability.getHolder() == holder && actual.stream().anyMatch(item -> item == capability),
                    "invalid_result", path);
        }
    }

    private static void requireReferences(List<ListenerModule> actual, List<ListenerModule> expected, String path) {
        require(actual.size() == expected.size(), "invalid_result", path);
        for (int i = 0; i < actual.size(); i++) require(actual.get(i) == expected.get(i), "invalid_result", path);
    }

    private static void requireArea(AreaData actual, AreaData expected, String path) {
        require(actual != null && actual.getClass() == AreaData.class, "invalid_result", path);
        BlockPos first = actual.pos1();
        BlockPos second = actual.pos2();
        require(first != null && second != null && first.getClass() == BlockPos.class && second.getClass() == BlockPos.class && expected.pos1().equals(first) && expected.pos2().equals(second), "invalid_result", path);
    }

    private record Point(EditorId dimension, double x, double y, double z, float yaw, float pitch) {

        SpawnPointData resolve(ConfirmedTarget target) {
            return new SpawnPointData(target.level(dimension).dimension(), new Vec3(x, y, z), yaw, pitch);
        }
    }

    private record SlotPlan(JsonObject item, int cost, int maximum, int group, List<String> listeners, String path) {}

    private record ShopPlan(String sourceName, int money, List<AreaData> areas, EnumMap<ItemType, List<SlotPlan>> slots) {}

    private record TeamPlan(List<Point> spawns, List<JsonObject> kits, ShopPlan shop) {}

    private record Change(JsonObject defaultItem, int defaultCost, JsonObject changedItem, int changedCost, String path) {}

    private static final class Plan {

        final boolean cs;
        final Set<String> settingKeys;
        final String demolitionTeam;
        final List<AreaData> bombAreas;
        final AreaData area;
        final JsonObject config;
        final Point ending;
        final Map<String, TeamPlan> teams;
        final Map<String, Change> changes;
        final Set<String> required;
        final boolean returnGoods;
        final int templates;

        Plan(AreaData area, JsonObject config, Point ending, Map<String, TeamPlan> teams,
             Map<String, Change> changes, Set<String> required, int templates,
             boolean cs, String demolitionTeam, List<AreaData> bombAreas) {
            this.cs = cs;
            this.settingKeys = BoSettingSchema.forHolder(cs ? Holder.CS_GAME_MAPS : Holder.CS_DEATH_MATCH_MAPS).byKey().keySet();
            this.demolitionTeam = demolitionTeam;
            this.bombAreas = List.copyOf(bombAreas);
            this.area = area;
            this.config = config;
            this.ending = ending;
            this.teams = Map.copyOf(teams);
            this.changes = Collections.unmodifiableMap(new TreeMap<>(changes));
            this.required = Set.copyOf(required);
            returnGoods = required.contains("returnGoods");
            this.templates = templates;
        }

        static Plan parse(BoMapRuntimeEncoding input, boolean cs) {
            Budget budget = new Budget();
            JsonObject definition = envelope(budget.parse(input.definitionBytes(), "definition"), "definition");
            keys(definition, Set.of("mapName", "serverLevel", "mapArea", "capabilities", "teams"), "definition/data");
            require(string(definition.get("mapName"), "mapName").equals(input.mapName()) && string(definition.get("serverLevel"), "serverLevel").equals(input.dimension().toString()),
                    "invalid_input", "definition/data");
            require(input.requiredDimensions().size() <= 64 && input.requiredDimensions().contains(input.dimension()),
                    "invalid_input", "requiredDimensions");
            JsonObject config = object(budget.parse(input.configBytes(), "config"), "config");
            var schema = BoSettingSchema.forHolder(cs ? Holder.CS_GAME_MAPS : Holder.CS_DEATH_MATCH_MAPS);
            keys(config, schema.byKey().keySet(), "config");
            for (var descriptor : schema.descriptors()) {
                JsonElement value = config.get(descriptor.key());
                String path = "config/" + descriptor.key();
                switch (descriptor.kind()) {
                    case STRING -> string(value, path);
                    case INT32 -> integer(value, path);
                    case FLOAT32 -> floating(value, path);
                    case BOOLEAN -> require(value instanceof JsonPrimitive && value.getAsJsonPrimitive().isBoolean(), "invalid_input", path);
                }
            }
            JsonObject capabilities = object(definition.get("capabilities"), "capabilities");
            keys(capabilities, cs ? Set.of("GameEndTeleportCapability", "DemolitionModeCapability") : Set.of("GameEndTeleportCapability"), "capabilities");
            String demolitionTeam = null;
            ArrayList<AreaData> bombAreas = new ArrayList<>();
            AreaData mapArea = area(definition.get("mapArea"), "mapArea");
            if (cs) {
                JsonObject demolition = object(capabilities.get("DemolitionModeCapability"), "DemolitionModeCapability");
                keys(demolition, Set.of("bombAreas", "blastTeam"), "DemolitionModeCapability");
                String fixed = string(demolition.get("blastTeam"), "DemolitionModeCapability/blastTeam");
                for (String team : List.of("ct", "t"))
                    if (fixed.equals("cs_" + input.mapName() + "_" + team)) demolitionTeam = team;
                require(demolitionTeam != null, "invalid_input", "DemolitionModeCapability/blastTeam");
                JsonArray areas = array(demolition.get("bombAreas"), "DemolitionModeCapability/bombAreas");
                require(areas.size() <= LIMIT, "budget", "DemolitionModeCapability/bombAreas");
                for (JsonElement value : areas) {
                    AreaData bomb = area(value, "DemolitionModeCapability/bombAreas");
                    require(mapArea.isBlockPosInArea(bomb.pos1()) && mapArea.isBlockPosInArea(bomb.pos2()),
                            "invalid_input", "DemolitionModeCapability/bombAreas");
                    bombAreas.add(bomb);
                }
            }
            JsonElement end = capabilities.get("GameEndTeleportCapability");
            Point ending;
            if (end.isJsonPrimitive() && end.getAsJsonPrimitive().isString()) {
                require(end.getAsString().isEmpty(), "invalid_input", "GameEndTeleportCapability");
                ending = null;
            } else ending = point(end, input.requiredDimensions(), "GameEndTeleportCapability");
            Map<String, byte[]> companions = input.listenerDefinitions();
            require(companions.size() <= LIMIT && input.requiredListeners().size() <= LIMIT,
                    "budget", "listenerDefinitions");
            Set<String> required = new HashSet<>(companions.keySet());
            require(!required.contains("returnGoods"), "invalid_input", "listenerDefinitions/returnGoods");
            if (input.requiredListeners().contains("returnGoods")) required.add("returnGoods");
            require(required.equals(input.requiredListeners()), "invalid_input", "requiredListeners");
            Map<String, Change> changes = new TreeMap<>();
            for (var entry : companions.entrySet()) {
                String path = "listenerDefinitions/" + entry.getKey();
                require(!entry.getKey().isBlank(), "invalid_input", path);
                JsonObject change = envelope(budget.parse(entry.getValue(), path), path);
                keys(change, Set.of("moduleName", "defaultCost", "changedCost", "defaultItem", "changedItem"), path);
                require(entry.getKey().equals(string(change.get("moduleName"), path + "/moduleName")), "invalid_input", path);
                budget.templates(2, path);
                changes.put(entry.getKey(), new Change(item(change.get("defaultItem"), path + "/defaultItem"),
                        integer(change.get("defaultCost"), path + "/defaultCost"),
                        item(change.get("changedItem"), path + "/changedItem"),
                        integer(change.get("changedCost"), path + "/changedCost"), path));
            }
            JsonObject sourceTeams = object(definition.get("teams"), "teams");
            keys(sourceTeams, Set.copyOf(TEAM_NAMES), "teams");
            Map<String, TeamPlan> teams = new LinkedHashMap<>();
            for (String name : TEAM_NAMES) teams.put(name, team(sourceTeams.get(name), name, required,
                    input.requiredDimensions(), budget, cs));
            require(budget.slots == 50, "unsupported", "shopData");
            return new Plan(area(definition.get("mapArea"), "mapArea"), config, ending, teams,
                    changes, required, budget.templates, cs, demolitionTeam, bombAreas);
        }
    }

    private static TeamPlan team(JsonElement input, String name, Set<String> required,
                                 Set<EditorId> dimensions, Budget budget, boolean cs) {
        String path = "teams/" + name;
        JsonObject team = object(input, path);
        keys(team, Set.of("capabilities"), path);
        JsonObject caps = object(team.get("capabilities"), path + "/capabilities");
        boolean spectator = name.equals("spectator");
        Set<String> extra = Set.of("PauseCapability", "CompensationCapability",
                "TeamSwitchRestrictionCapability", "ColoredPlayerCapability");
        Set<String> expected = new HashSet<>(Set.of("SpawnPointCapability"));
        if (!spectator) {
            expected.addAll(Set.of("StartKitsCapability", "ShopCapability"));
            if (cs) expected.addAll(extra);
        }
        keys(caps, expected, path + "/capabilities");
        if (cs && !spectator) for (String key : extra)
            require(string(caps.get(key), path + "/" + key).isEmpty(), "invalid_input", path + "/" + key);
        ArrayList<Point> spawns = new ArrayList<>();
        JsonArray offered = array(caps.get("SpawnPointCapability"), path + "/SpawnPointCapability");
        require(offered.size() <= LIMIT, "budget", path + "/SpawnPointCapability");
        for (int i = 0; i < offered.size(); i++) spawns.add(point(offered.get(i), dimensions, path + "/SpawnPointCapability/" + i));
        if (spectator) return new TeamPlan(List.copyOf(spawns), List.of(), null);
        ArrayList<JsonObject> kits = new ArrayList<>();
        JsonArray kitArray = array(caps.get("StartKitsCapability"), path + "/StartKitsCapability");
        budget.templates(kitArray.size(), path + "/StartKitsCapability");
        for (int i = 0; i < kitArray.size(); i++) kits.add(item(kitArray.get(i), path + "/StartKitsCapability/" + i));
        return new TeamPlan(List.copyOf(spawns), List.copyOf(kits), shop(caps.get("ShopCapability"), required, budget, path + "/ShopCapability"));
    }

    private static ShopPlan shop(JsonElement input, Set<String> required, Budget budget, String path) {
        JsonObject shop = object(input, path);
        keys(shop, Set.of("mapName", "defaultMoney", "areas", "shopData"), path);
        String source = string(shop.get("mapName"), path + "/mapName");
        int money = integer(shop.get("defaultMoney"), path + "/defaultMoney");
        JsonArray offeredAreas = array(shop.get("areas"), path + "/areas");
        require(offeredAreas.size() <= LIMIT, "budget", path + "/areas");
        ArrayList<AreaData> areas = new ArrayList<>();
        for (int i = 0; i < offeredAreas.size(); i++) areas.add(area(offeredAreas.get(i), path + "/areas/" + i));
        JsonObject categories = object(shop.get("shopData"), path + "/shopData");
        keys(categories, Set.of("EQUIPMENT", "PISTOL", "MID_RANK", "RIFLE", "THROWABLE"), path + "/shopData");
        EnumMap<ItemType, List<SlotPlan>> slots = new EnumMap<>(ItemType.class);
        for (ItemType type : ItemType.values()) {
            JsonArray offered = array(categories.get(type.name()), path + "/shopData/" + type);
            require(offered.size() == type.slotCount(), "unsupported", path + "/shopData/" + type);
            ArrayList<SlotPlan> planned = new ArrayList<>();
            for (int i = 0; i < offered.size(); i++) {
                String slotPath = path + "/shopData/" + type + "/" + i;
                JsonObject slot = object(offered.get(i), slotPath);
                keys(slot, Set.of("ItemStack", "defaultCost", "maxBuyCount", "groupId", "listenerModule"), slotPath);
                budget.templates(1, slotPath);
                require(++budget.slots <= LIMIT, "budget", slotPath);
                JsonArray names = array(slot.get("listenerModule"), slotPath + "/listenerModule");
                require(names.size() <= LIMIT && (long) budget.references + names.size() <= LIMIT, "budget", slotPath + "/listenerModule");
                budget.references += names.size();
                ArrayList<String> listeners = new ArrayList<>();
                for (JsonElement entry : names) {
                    String name = string(entry, slotPath + "/listenerModule");
                    require(required.contains(name), "unsupported", slotPath + "/listenerModule");
                    listeners.add(name);
                }
                planned.add(new SlotPlan(item(slot.get("ItemStack"), slotPath + "/ItemStack"),
                        integer(slot.get("defaultCost"), slotPath + "/defaultCost"),
                        integer(slot.get("maxBuyCount"), slotPath + "/maxBuyCount"),
                        integer(slot.get("groupId"), slotPath + "/groupId"), List.copyOf(listeners), slotPath));
            }
            slots.put(type, List.copyOf(planned));
        }
        return new ShopPlan(source, money, List.copyOf(areas), slots);
    }

    private static final class Budget {

        int bytes;
        int templates;
        int slots;
        int references;

        JsonElement parse(byte[] input, String path) {
            require(input != null && (long) bytes + input.length <= ExactJson.MAX_UTF8_BYTES, "budget", path);
            bytes += input.length;
            try {
                String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(input)).toString();
                return ExactJson.parse(text).toJson();
            } catch (CharacterCodingException invalid) {
                throw failure("invalid_input", path);
            } catch (JsonContractException invalid) {
                throw failure(invalid.code().equals("LIMIT_EXCEEDED") ? "budget" : "invalid_input", path + invalid.path());
            }
        }

        void templates(int count, String path) {
            require(count >= 0 && (long) templates + count <= LIMIT, "budget", path);
            templates += count;
        }
    }

    private static JsonObject envelope(JsonElement input, String path) {
        JsonObject envelope = object(input, path);
        keys(envelope, Set.of("version", "data"), path);
        require(integer(envelope.get("version"), path + "/version") == 1, "unsupported", path + "/version");
        return object(envelope.get("data"), path + "/data");
    }

    private static Point point(JsonElement input, Set<EditorId> dimensions, String path) {
        JsonObject point = object(input, path);
        keys(point, Set.of("Dimension", "Position", "Yaw", "Pitch"), path);
        String dimensionName = string(point.get("Dimension"), path + "/Dimension");
        EditorId dimension;
        try {
            dimension = EditorId.parse(dimensionName);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_input", path + "/Dimension");
        }
        require(dimensions.contains(dimension), "invalid_input", path + "/Dimension");
        JsonArray coordinates = array(point.get("Position"), path + "/Position");
        require(coordinates.size() == 3, "invalid_input", path + "/Position");
        return new Point(dimension, decimal(coordinates.get(0), path), decimal(coordinates.get(1), path),
                decimal(coordinates.get(2), path), floating(point.get("Yaw"), path + "/Yaw"),
                floating(point.get("Pitch"), path + "/Pitch"));
    }

    private static AreaData area(JsonElement input, String path) {
        JsonObject area = object(input, path);
        keys(area, Set.of("Position1", "Position2"), path);
        return new AreaData(position(area.get("Position1"), path + "/Position1"),
                position(area.get("Position2"), path + "/Position2"));
    }

    private static BlockPos position(JsonElement input, String path) {
        JsonArray position = array(input, path);
        require(position.size() == 3, "invalid_input", path);
        return new BlockPos(integer(position.get(0), path), integer(position.get(1), path), integer(position.get(2), path));
    }

    private static JsonObject item(JsonElement input, String path) {
        // The shared native persistence codec owns the complete payload and its version checks.
        return object(input, path).deepCopy();
    }

    private static JsonObject object(JsonElement input, String path) {
        require(input != null && input.isJsonObject(), "invalid_input", path);
        return input.getAsJsonObject();
    }

    private static JsonArray array(JsonElement input, String path) {
        require(input != null && input.isJsonArray(), "invalid_input", path);
        return input.getAsJsonArray();
    }

    private static void keys(JsonObject input, Set<String> expected, String path) {
        require(input.keySet().equals(expected), "unsupported", path);
    }

    private static String string(JsonElement input, String path) {
        require(input instanceof JsonPrimitive && input.getAsJsonPrimitive().isString(), "invalid_input", path);
        return input.getAsString();
    }

    private static int integer(JsonElement input, String path) {
        require(input instanceof JsonPrimitive && input.getAsJsonPrimitive().isNumber(), "invalid_input", path);
        try {
            return input.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw failure("invalid_input", path);
        }
    }

    private static double decimal(JsonElement input, String path) {
        require(input instanceof JsonPrimitive && input.getAsJsonPrimitive().isNumber(), "invalid_input", path);
        double value = input.getAsDouble();
        require(Double.isFinite(value), "invalid_input", path);
        return value;
    }

    private static float floating(JsonElement input, String path) {
        float value = (float) decimal(input, path);
        require(Float.isFinite(value), "invalid_input", path);
        return value;
    }

    private static void checkpoint(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw failure("cancelled", "runtime_map");
    }

    private static void require(boolean condition, String reason, String path) {
        if (!condition) throw failure(reason, path);
    }

    private static DocumentCodecException failure(String reason, String path) {
        return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR,
                EditorId.parse("blockoffensive:runtime_factory/" + reason), path,
                new TextContent.Message("blockoffensive.editor.runtime_factory." + reason, List.of()))));
    }
}
