package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor.*;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** BO-owned field placement from prototype/inspector.js; no widget or command identity inference. */
final class BoInspectorPresentation {

    private static final Map<String, List<String>> RULES = rules();

    private BoInspectorPresentation() {}

    static List<Field> fields(ObjectNode node, List<Field> fields) {
        if (node == null || fields.isEmpty()) return fields;
        Object value = node.value().content();
        if (value instanceof BoMapRoot) {
            List<Field> result = new ArrayList<>();
            for (Field field : fields) result.add(map(field));
            // Stable ordering preserves each group's schema order when a future field is added.
            result.sort(Comparator.comparingInt(BoInspectorPresentation::mapOrder));
            return List.copyOf(result);
        }
        if (value instanceof MapPoint) return fields.stream().map(field -> {
            String property = field.property();
            if (List.of("x", "y", "z").contains(property))
                return vector(field, "overview", "position", "position", property);
            if (property.equals("yaw") || property.equals("pitch"))
                return decorate(withUnit(field, "degrees"), "overview", "orientation", "orientation",
                        message("compact." + property), Accent.NONE);
            return decorate(field, "overview", "identity", property, field.label(), Accent.NONE);
        }).toList();
        if (value instanceof MapArea) return fields.stream().map(field -> {
            String property = field.property();
            if (property.startsWith("first/") || property.startsWith("second/")) {
                String[] parts = property.split("/");
                return vector(field, "boundary", parts[0], parts[0], parts[1]);
            }
            return decorate(field, "boundary", "identity", property, field.label(), Accent.NONE);
        }).toList();
        if (value instanceof ChangeShopItem) return changePrices(fields);
        String group = value instanceof MapShop ? "shop" : value instanceof BoShopSlot ? "slot" : "item";
        return fields.stream().map(field -> decorate(field, "overview", group, field.property(),
                field.label(), Accent.NONE)).toList();
    }

    /** The module owns its paired price row; generic forms only consume this metadata. */
    static List<Field> changePrices(List<Field> fields) {
        return fields.stream().map(field -> decorate(field, "overview", "rule",
                List.of("defaultCost", "changedCost").contains(field.property()) ? "prices" : field.property(),
                field.label(), Accent.NONE)).toList();
    }

    private static Field map(Field field) {
        String property = field.property();
        if (property.startsWith("boundary/")) {
            String[] parts = property.split("/");
            return vector(field, "boundary", parts[1], parts[1], parts[2]);
        }
        if (property.startsWith("settings/")) {
            String key = property.substring("settings/".length());
            if (List.of("displayName", "iconTexture", "backgroundTexture").contains(key))
                return decorate(field, "overview", key.equals("displayName") ? "identity" : "appearance",
                        property, field.label(), Accent.NONE);
            String group = RULES.entrySet().stream().filter(entry -> entry.getValue().contains(key))
                    .map(Map.Entry::getKey).findFirst().orElse("other");
            Field presented = decorate(field, "rules", group, property, field.label(), Accent.NONE);
            String dependency = switch (key) {
                case "autoStartTime" -> "autoStart";
                case "readyStartTime" -> "readyStartEnabled";
                default -> null;
            };
            if (dependency == null) return presented;
            Presentation layout = presented.presentation().orElseThrow();
            return field.presented(new Presentation(layout.pageId(), layout.pageLabel(), layout.groupId(),
                    layout.groupLabel(), layout.rowId(), layout.compactLabel(), layout.accent(),
                    Optional.of(new Dependency("settings/" + dependency, "true", message("dependency_disabled")))));
        }
        return decorate(field, "overview", "identity", property, field.label(), Accent.NONE);
    }

    private static int mapOrder(Field field) {
        Presentation layout = field.presentation().orElseThrow();
        if (layout.pageId().equals("overview")) {
            int index = List.of("name", "settings/displayName", "dimension", "settings/iconTexture", "settings/backgroundTexture")
                    .indexOf(field.property());
            return index < 0 ? 90 : index;
        }
        if (layout.pageId().equals("boundary")) return 10_000;
        int rank = 100;
        for (var entry : RULES.entrySet()) {
            int index = entry.getValue().indexOf(field.property().substring("settings/".length()));
            if (index >= 0) return rank + index;
            rank += 100;
        }
        return 9_000;
    }

    private static Field vector(Field field, String page, String group, String row, String axis) {
        return decorate(withUnit(field, "blocks"), page, group, row,
                new TextContent.Literal(axis.toUpperCase(java.util.Locale.ROOT)),
                Accent.valueOf(axis.toUpperCase(java.util.Locale.ROOT)));
    }

    private static Field withUnit(Field field, String unit) {
        return new Field(field.property(), field.label(), field.kind(), field.raw(),
                BoDocumentEditor.message("unit." + unit), field.choices());
    }

    private static Field decorate(Field field, String page, String group, String row, TextContent compact, Accent accent) {
        return field.presented(new Presentation(page, message("page." + page), group,
                message("group." + group), row, compact, accent));
    }

    private static TextContent message(String key) {
        return BoDocumentEditor.message("inspector." + key);
    }

    private static Map<String, List<String>> rules() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        result.put("start", List.of("allowJoinInProgress", "autoStart", "autoStartTime", "readyStartEnabled", "readyStartTime"));
        result.put("round", List.of("winnerRound", "overtimeRound", "warmUpTime", "waitingTime", "roundTimeLimit", "winnerWaitingTime", "pauseTime", "knifeSelection"));
        result.put("match", List.of("isTDM", "matchTimeLimit"));
        result.put("team", List.of("tLimit", "ctLimit", "allowFriendlyFire"));
        result.put("player", List.of("minAssistDamageRatio", "allowSpecAttach", "teammateGlow", "hideEnemyNameTag", "spawnProtectionTime", "enemyGlow"));
        result.put("equipment", List.of("magazineMode"));
        result.put("economy", List.of("startEconomy", "closeShopTime", "knifeKillEconomy", "smgKillEconomy", "sniperKillEconomy", "shotgunKillEconomy", "defaultKillEconomy", "defaultLoserEconomy", "compensationBase", "tDeathRewardPer", "defuseEconomy", "timeoutEconomy", "aceEconomy", "defuseBombEconomy", "detonateBombEconomy"));
        result.put("bomb", List.of("c4InstantKillRadius"));
        return java.util.Collections.unmodifiableMap(result);
    }
}
