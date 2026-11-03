package net.ptcrys.blockoffensive.editor.settings;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.settings.BoSettingDescriptor.Category;
import net.ptcrys.blockoffensive.editor.settings.BoSettingDescriptor.Unit;
import net.ptcrys.blockoffensive.editor.settings.BoSettingDescriptor.ValueKind;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Ordered schemas of settings actually emitted by the two legacy BO holders. */
public final class BoSettingSchema {

    private static final BoSettingSchema CS = new BoSettingSchema(Holder.CS_GAME_MAPS, List.of(
            setting("displayName", ValueKind.STRING, Category.MAP, Unit.NONE, "\"\""),
            setting("iconTexture", ValueKind.STRING, Category.MAP, Unit.NONE, "\"\""),
            setting("backgroundTexture", ValueKind.STRING, Category.MAP, Unit.NONE, "\"\""),
            setting("allowJoinInProgress", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "true"),
            setting("autoStart", ValueKind.BOOLEAN, Category.MATCH, Unit.NONE, "true"),
            setting("autoStartTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "6000"),
            setting("readyStartEnabled", ValueKind.BOOLEAN, Category.MATCH, Unit.NONE, "true"),
            setting("readyStartTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "200"),
            setting("minAssistDamageRatio", ValueKind.FLOAT32, Category.PLAYER, Unit.RATIO, "0.25"),
            setting("teammateGlow", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "false"),
            setting("hideEnemyNameTag", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "true"),
            setting("allowFriendlyFire", ValueKind.BOOLEAN, Category.TEAM, Unit.NONE, "false"),
            setting("allowSpecAttach", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "true"),
            setting("magazineMode", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "false"),
            setting("knifeKillEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "1500"),
            setting("smgKillEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "600"),
            setting("sniperKillEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "100"),
            setting("shotgunKillEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "900"),
            setting("defaultKillEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "300"),
            setting("ctLimit", ValueKind.INT32, Category.TEAM, Unit.NONE, "5"),
            setting("tLimit", ValueKind.INT32, Category.TEAM, Unit.NONE, "5"),
            setting("winnerRound", ValueKind.INT32, Category.MATCH, Unit.NONE, "13"),
            setting("overtimeRound", ValueKind.INT32, Category.MATCH, Unit.NONE, "3"),
            setting("pauseTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "1200"),
            setting("winnerWaitingTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "160"),
            setting("warmUpTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "1200"),
            setting("waitingTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "300"),
            setting("roundTimeLimit", ValueKind.INT32, Category.MATCH, Unit.TICKS, "2300"),
            setting("startEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "800"),
            setting("defaultLoserEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "1400"),
            setting("defuseEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "600"),
            setting("compensationBase", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "500"),
            setting("tDeathRewardPer", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "50"),
            setting("closeShopTime", ValueKind.INT32, Category.ECONOMY, Unit.TICKS, "200"),
            setting("knifeSelection", ValueKind.BOOLEAN, Category.MATCH, Unit.NONE, "false"),
            setting("c4InstantKillRadius", ValueKind.INT32, Category.BOMB, Unit.BLOCKS, "20"),
            setting("timeoutEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "3250"),
            setting("aceEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "3250"),
            setting("defuseBombEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "3500"),
            setting("detonateBombEconomy", ValueKind.INT32, Category.ECONOMY, Unit.NONE, "3500")));

    private static final BoSettingSchema DM = new BoSettingSchema(Holder.CS_DEATH_MATCH_MAPS, List.of(
            setting("isTDM", ValueKind.BOOLEAN, Category.TEAM, Unit.NONE, "false"),
            setting("displayName", ValueKind.STRING, Category.MAP, Unit.NONE, "\"\""),
            setting("iconTexture", ValueKind.STRING, Category.MAP, Unit.NONE, "\"\""),
            setting("backgroundTexture", ValueKind.STRING, Category.MAP, Unit.NONE, "\"\""),
            setting("allowJoinInProgress", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "true"),
            setting("autoStart", ValueKind.BOOLEAN, Category.MATCH, Unit.NONE, "true"),
            setting("autoStartTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "6000"),
            setting("readyStartEnabled", ValueKind.BOOLEAN, Category.MATCH, Unit.NONE, "true"),
            setting("readyStartTime", ValueKind.INT32, Category.MATCH, Unit.TICKS, "200"),
            setting("minAssistDamageRatio", ValueKind.FLOAT32, Category.PLAYER, Unit.RATIO, "0.25"),
            setting("enemyGlow", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "false"),
            setting("allowSpecAttach", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "true"),
            setting("magazineMode", ValueKind.BOOLEAN, Category.PLAYER, Unit.NONE, "false"),
            setting("matchTimeLimit", ValueKind.INT32, Category.MATCH, Unit.TICKS, "12000"),
            setting("spawnProtectionTime", ValueKind.INT32, Category.PLAYER, Unit.SECONDS, "6")));

    private final Holder holder;
    private final List<BoSettingDescriptor> descriptors;
    private final Map<String, BoSettingDescriptor> byKey;

    private BoSettingSchema(Holder holder, List<BoSettingDescriptor> descriptors) {
        this.holder = holder;
        this.descriptors = List.copyOf(descriptors);
        LinkedHashMap<String, BoSettingDescriptor> indexed = new LinkedHashMap<>();
        for (BoSettingDescriptor descriptor : descriptors) {
            if (indexed.put(descriptor.key(), descriptor) != null) {
                throw new IllegalStateException("duplicate BO setting key");
            }
        }
        this.byKey = Collections.unmodifiableMap(indexed);
    }

    public static BoSettingSchema forHolder(Holder holder) {
        return switch (Objects.requireNonNull(holder, "holder")) {
            case CS_GAME_MAPS -> CS;
            case CS_DEATH_MATCH_MAPS -> DM;
        };
    }

    public Holder holder() {
        return holder;
    }

    public List<BoSettingDescriptor> descriptors() {
        return descriptors;
    }

    public Map<String, BoSettingDescriptor> byKey() {
        return byKey;
    }

    private static BoSettingDescriptor setting(String key, ValueKind kind, Category category,
                                               Unit unit, String defaultJson) {
        return new BoSettingDescriptor(key, kind, category, unit, ExactJson.parse(defaultJson),
                new TextContent.Message("blockoffensive.editor.settings.label." + key, List.of()));
    }
}
