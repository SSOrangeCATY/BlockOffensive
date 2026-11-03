package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.*;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor.*;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceRef;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/** Edits understood item state without changing any locked asset or display selection. */
final class BoWeaponItemEditor {

    private BoWeaponItemEditor() {}

    static List<Field> fields(ObjectNode node) {
        List<Field> fields = new ArrayList<>();
        if (gun(node) != null) {
            TaczGun value = gun(node);
            fields.add(BoDocumentEditor.field("count", Kind.INTEGER, Integer.toString(value.count())));
            fields.add(new Field("fireMode", BoDocumentEditor.message("field.fire_mode"), Kind.CHOICE,
                    value.fireMode().name(), new TextContent.Literal(""),
                    List.of(TaczGun.FireMode.values()).stream().map(mode -> new Choice(mode.name(),
                            BoDocumentEditor.message("fire_mode." + mode.name().toLowerCase(java.util.Locale.ROOT)))).toList()));
            fields.add(BoDocumentEditor.field("bulletInBarrel", Kind.BOOLEAN, Boolean.toString(value.bulletInBarrel())));
            fields.add(BoDocumentEditor.field("ammoCount", Kind.INTEGER, Integer.toString(value.ammoCount())));
            fields.add(optionalField("dummyAmmo", value.dummyAmmo()));
            fields.add(optionalField("maxDummyAmmo", value.maxDummyAmmo()));
        } else if (melee(node) != null) {
            LrMelee value = melee(node);
            fields.add(BoDocumentEditor.field("count", Kind.INTEGER, Integer.toString(value.count())));
            fields.add(BoDocumentEditor.field("damage", Kind.INTEGER, Integer.toString(value.damage())));
        }
        return List.copyOf(fields);
    }

    static ObjectNode apply(ObjectCatalog catalog, ObjectNode node, String property, String raw) {
        TaczGun gun = gun(node);
        if (gun != null) {
            if (fields(node).stream().noneMatch(field -> field.property().equals(property)))
                throw new IllegalArgumentException("gun field");
            TaczGun next = new TaczGun(gun.gunId(), gun.gunResource(), gun.displayId(), gun.displayResource(),
                    property.equals("count") ? BoDocumentEditor.integer(raw) : gun.count(),
                    property.equals("fireMode") ? TaczGun.FireMode.valueOf(raw) : gun.fireMode(),
                    property.equals("bulletInBarrel") ? bool(raw) : gun.bulletInBarrel(),
                    property.equals("ammoCount") ? BoDocumentEditor.integer(raw) : gun.ammoCount(),
                    property.equals("dummyAmmo") ? optional(raw) : gun.dummyAmmo(),
                    property.equals("maxDummyAmmo") ? optional(raw) : gun.maxDummyAmmo());
            return gun.equals(next) ? node : catalog.capture(node.id(), node.parent(), node.role(),
                    node.value().typeId(), TaczGun.class, next);
        }
        LrMelee melee = melee(node);
        if (melee == null || !(property.equals("count") || property.equals("damage")))
            throw new IllegalArgumentException("melee field");
        LrMelee next = new LrMelee(melee.weaponId(), melee.weaponResource(), melee.displayId(), melee.displayResource(),
                property.equals("count") ? BoDocumentEditor.integer(raw) : melee.count(),
                property.equals("damage") ? BoDocumentEditor.integer(raw) : melee.damage());
        return melee.equals(next) ? node : catalog.capture(node.id(), node.parent(), node.role(),
                node.value().typeId(), LrMelee.class, next);
    }

    /** Identity contains both versioned references; equal asset ids never collapse old versions. */
    static String token(ObjectNode node) {
        TaczGun gun = gun(node);
        if (gun != null) return node.value().typeId() + "|" + gun.gunId() + "|" + reference(gun.gunResource()) + "|" + gun.displayId().map(Object::toString).orElse("") + "|" + gun.displayResource().map(BoWeaponItemEditor::reference).orElse("") + "|" + node.id();
        LrMelee melee = melee(node);
        if (melee != null) return node.value().typeId() + "|" + melee.weaponId() + "|" + reference(melee.weaponResource()) + "|" + melee.displayId().map(Object::toString).orElse("") + "|" + melee.displayResource().map(BoWeaponItemEditor::reference).orElse("") + "|" + node.id();
        return node.value().typeId().toString();
    }

    static java.util.Optional<Choice> retainedChoice(ObjectNode node) {
        TaczGun gun = gun(node);
        LrMelee melee = melee(node);
        if (gun == null && melee == null) return java.util.Optional.empty();
        return java.util.Optional.of(new Choice(token(node), new TextContent.Message(
                "blockoffensive.editor.workbench.item_keep_locked", List.of(
                        new TextContent.NestedArgument(BoObjectLabels.itemName(gun != null ? gun.gunId() : melee.weaponId()))))));
    }

    private static TaczGun gun(ObjectNode node) {
        return node.value().typeId().equals(WeaponItemValues.TACZ_GUN) && node.value().content() instanceof TaczGun gun ? gun : null;
    }

    private static LrMelee melee(ObjectNode node) {
        return node.value().typeId().equals(WeaponItemValues.LR_MELEE) && node.value().content() instanceof LrMelee melee ? melee : null;
    }

    private static Field optionalField(String property, OptionalInt value) {
        return new Field(property, BoDocumentEditor.message("field." + property), Kind.INTEGER,
                value.isPresent() ? Integer.toString(value.getAsInt()) : "",
                BoDocumentEditor.message("unit.optional_ammo"));
    }

    private static OptionalInt optional(String raw) {
        return raw.isEmpty() ? OptionalInt.empty() : OptionalInt.of(BoDocumentEditor.integer(raw));
    }

    private static boolean bool(String raw) {
        if (raw.equals("true")) return true;
        if (raw.equals("false")) return false;
        throw new IllegalArgumentException("boolean");
    }

    private static String reference(ResourceRef ref) {
        return ref.resourceId() + "/" + ref.versionId();
    }
}
