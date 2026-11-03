package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.LrMelee;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.TaczGun;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** One display traversal; ordinals are presentation only and never become object addresses. */
final class BoObjectLabels {

    private record Group(Optional<UUID> parent, String role, String category) {}

    private final Map<Group, Integer> ordinals = new HashMap<>();

    TextContent label(ObjectNode node) {
        Object value = node.value().content();
        String role = node.role().toString();
        String category = node.value().typeId() + (value instanceof BoShopSlot slot ? "|" + slot.category() : "");
        String ordinal = String.format(Locale.ROOT, "%02d", ordinals.merge(new Group(node.parent(), role, category), 1, Integer::sum));
        if (value instanceof MapTeam team && node.value().typeId().equals(MapDomainValues.TEAM))
            return message("team." + team.name());
        if (value instanceof BoShopSlot slot)
            return message("slot", nested(message("category." + slot.category().path())), literal(ordinal));
        return switch (role) {
            case "fpsmatch:boundary" -> message("boundary");
            case "fpsmatch:ending" -> message("ending");
            case "fpsmatch:spawn" -> message("spawn", literal(ordinal));
            case "fpsmatch:shop" -> message("shop");
            case "fpsmatch:shop_area" -> message("shop_area", literal(ordinal));
            case "fpsmatch:bomb_area" -> message("bomb_area", literal(ordinal));
            case "blockoffensive:demolition" -> message("demolition");
            case "fpsmatch:kit" -> message("kit", literal(ordinal), nested(item(node)));
            case "fpsmatch:slot_item" -> item(node);
            case "fpsmatch:default_item" -> message("default_item", nested(item(node)));
            case "fpsmatch:changed_item" -> message("changed_item", nested(item(node)));
            case "fpsmatch:listener" -> value instanceof ReturnGoods ? message("return_goods", literal(ordinal)) : value instanceof ChangeShopItem ? message("change_item", literal(ordinal)) : message("listener", literal(ordinal), literal(node.value().typeId().toString()));
            default -> message("unknown", literal(role), literal(node.value().typeId().toString()), literal(ordinal));
        };
    }

    private static TextContent item(ObjectNode node) {
        Object value = node.value().content();
        if (node.value().typeId().equals(MapDomainValues.EMPTY_ITEM) && value instanceof EmptyItem) return message("empty_item");
        if (value instanceof BasicItem item) return itemName(item.itemId());
        if (value instanceof TaczGun gun) return itemName(gun.gunId());
        if (value instanceof LrMelee weapon) return itemName(weapon.weaponId());
        return message("item", literal(node.value().typeId().toString()));
    }

    /** Explicit known names; unknown integrations retain their real identity rather than a guessed key. */
    static TextContent itemName(EditorId id) {
        var gun = net.ptcrys.fpsmatch.editor.common.domain.weapon.assets.TaczBuiltinAssetFormat.assets().stream()
                .filter(asset -> asset.type().equals(net.ptcrys.fpsmatch.editor.common.domain.weapon.WeaponItemValues.TACZ_GUN_ASSET) && asset.id().equals(id)).findFirst();
        if (gun.isPresent()) return new TextContent.Message(gun.get().labelKey(), List.of());
        String key = switch (id.toString()) {
            case "minecraft:apple", "minecraft:golden_apple", "minecraft:diamond", "minecraft:iron_helmet", "fpsmatch:flash_bomb", "blockoffensive:bomb_disposal_kit", "lrtactical:karambit" -> "item." + id.namespace() + "." + id.path();
            case "minecraft:jungle_log" -> "block.minecraft.jungle_log";
            case "csgrenades:molotov" -> "blockoffensive.editor.workbench.item_name.molotov";
            case "tacz:deagle" -> "tacz.gun.deagle.name";
            default -> null;
        };
        return key == null ? new TextContent.Literal(id.toString()) : new TextContent.Message(key, List.of());
    }

    private static TextContent.LiteralArgument literal(String text) {
        return new TextContent.LiteralArgument(text);
    }

    private static TextContent.NestedArgument nested(TextContent text) {
        return new TextContent.NestedArgument(text);
    }

    private static TextContent.Message message(String key, TextContent.Argument... arguments) {
        return new TextContent.Message("blockoffensive.editor.workbench.object." + key, List.of(arguments));
    }
}
