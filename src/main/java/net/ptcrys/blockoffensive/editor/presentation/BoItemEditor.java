package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.domain.item.*;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.*;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.assets.LrBuiltinAssetFormat;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.assets.TaczBuiltinAssetFormat;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor.*;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.core.session.EditorResourceContext;
import net.ptcrys.fpsmatch.editor.core.session.ResourceProducerCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;

import java.util.*;

/** Item editing capabilities are declarations from the bound registry, never a Minecraft scan. */
final class BoItemEditor {

    private static final EditorId ITEM = EditorId.parse("fpsmatch:item");
    private final ObjectCatalog catalog;
    private final Map<EditorId, ObjectType<?>> types = new TreeMap<>();
    private final Map<EditorId, BasicItemType> profiles = new TreeMap<>();
    private final Map<String, BasicItem> replacements = new LinkedHashMap<>();
    private final Map<String, EditorId> replacementTypes = new LinkedHashMap<>();
    private final Map<String, LrMelee> meleeReplacements = new LinkedHashMap<>();
    private final Map<ResourceRef, TextContent> meleeLabels = new HashMap<>();
    private final Map<String, TaczGun> gunReplacements = new LinkedHashMap<>();
    private final Map<String, TextContent> gunLabels = new HashMap<>();
    private final List<Choice> choices;
    private final EditorResourceContext resources;
    private final ExtensionRegistry registry;

    BoItemEditor(ExtensionRegistry registry, ObjectCatalog catalog) {
        this(registry, catalog, null);
    }

    BoItemEditor(ExtensionRegistry registry, ObjectCatalog catalog, EditorResourceContext resources) {
        this.catalog = catalog;
        this.registry = registry;
        this.resources = resources;
        if (resources != null) resources.requireRegistry(registry);
        registry.entries(ValueTypes.KIND).forEach((id, type) -> {
            if (type instanceof ObjectType<?> object && ITEM.equals(object.role()) && !catalog.activationFailures().containsKey(id)) {
                types.put(id, object);
                if (type instanceof BasicItemType basic && id.equals(basic.typeId())) profiles.put(id, basic);
            }
        });
        List<Choice> options = new ArrayList<>();
        if (types.containsKey(MapDomainValues.EMPTY_ITEM)) options.add(new Choice(MapDomainValues.EMPTY_ITEM.toString(),
                new TextContent.Message("blockoffensive.editor.workbench.item_choice", List.of(
                        new TextContent.NestedArgument(BoDocumentEditor.message("object.empty_item")),
                        new TextContent.LiteralArgument(MapDomainValues.EMPTY_ITEM.toString())))));
        profiles.forEach((typeId, profile) -> profile.acceptedItems().forEach((itemId, mode) -> {
            if (options.size() >= 8192) throw BoDocumentEditor.invalid("item/choices");
            String token = typeId + "|" + itemId;
            replacements.put(token, new BasicItem(itemId, 1, mode == BasicItemType.TagMode.DAMAGE ? OptionalInt.of(0) : OptionalInt.empty()));
            replacementTypes.put(token, typeId);
            options.add(new Choice(token, new TextContent.Message("blockoffensive.editor.workbench.item_choice", List.of(
                    new TextContent.NestedArgument(BoObjectLabels.itemName(itemId)), new TextContent.LiteralArgument(typeId.toString())))));
        }));
        if (resources != null && types.containsKey(WeaponItemValues.LR_MELEE)) {
            var producers = ResourceProducerCatalog.activate(registry);
            int[] ordinal = { 0 };
            resources.catalog().ifPresent(directory -> directory.versions().values().stream()
                    .sorted(Comparator.comparing((ResourceVersion version) -> version.resourceId().toString())
                            .thenComparing(version -> version.id().toString()))
                    .forEach(version -> {
                        var logical = directory.resources().get(version.resourceId());
                        if (logical == null || !logical.type().equals(WeaponItemValues.LR_MELEE_ASSET) || !version.importer().equals(WeaponItemValues.LR_IMPORTER) || !version.importerVersion().equals("1") || !version.settings().equals(LrBuiltinAssetFormat.Asset.MELEE.settings())) return;
                        // The directory was really validated with this exact registry; keep the contribution
                        // checks explicit so no declaration-only producer becomes a selectable weapon.
                        var producer = producers.requireContribution(version);
                        var validator = producers.requireValidationContribution(version);
                        if (!registry.metadata().contributions().get(producer).owner().equals(WeaponItemValues.LR_MODULE) || !registry.metadata().contributions().get(validator).owner().equals(WeaponItemValues.LR_MODULE)) return;
                        if (options.size() >= 8192) throw BoDocumentEditor.invalid("item/choices");
                        String token = WeaponItemValues.LR_MELEE + "|" + LrBuiltinAssetFormat.KARAMBIT + "|" + logical.id() + "|" + version.id();
                        meleeReplacements.put(token, new LrMelee(LrBuiltinAssetFormat.KARAMBIT,
                                new ResourceRef(logical.id(), version.id()), Optional.empty(), Optional.empty(), 1, 0));
                        TextContent label = new TextContent.Message("blockoffensive.editor.workbench.weapon_choice", List.of(
                                new TextContent.NestedArgument(BoObjectLabels.itemName(LrBuiltinAssetFormat.KARAMBIT)),
                                new TextContent.LiteralArgument(String.format(Locale.ROOT, "%02d", ++ordinal[0])),
                                new TextContent.NestedArgument(BoDocumentEditor.message(version.id().equals(logical.currentVersion()) ? "version_current" : "version_retained"))));
                        meleeLabels.put(new ResourceRef(logical.id(), version.id()), label);
                        options.add(new Choice(token, label));
                    }));
        }
        if (resources != null && types.containsKey(WeaponItemValues.TACZ_GUN)) {
            var producers = ResourceProducerCatalog.activate(registry);
            var ordinals = new HashMap<EditorId, Integer>();
            resources.catalog().ifPresent(directory -> directory.versions().values().stream()
                    .sorted(Comparator.comparing((ResourceVersion version) -> version.settings().getOrDefault("assetId", ""))
                            .thenComparing(version -> version.resourceId().toString()).thenComparing(version -> version.id().toString()))
                    .forEach(version -> {
                        var logical = directory.resources().get(version.resourceId());
                        if (logical == null || !logical.type().equals(WeaponItemValues.TACZ_GUN_ASSET)) return;
                        var asset = TaczBuiltinAssetFormat.asset(version, logical.type()).orElse(null);
                        if (asset == null) return;
                        var producer = producers.requireContribution(version);
                        var validator = producers.requireValidationContribution(version);
                        if (!registry.metadata().contributions().get(producer).owner().equals(WeaponItemValues.TACZ_MODULE) || !registry.metadata().contributions().get(validator).owner().equals(WeaponItemValues.TACZ_MODULE)) return;
                        if (options.size() >= 8192) throw BoDocumentEditor.invalid("item/choices");
                        var ref = new ResourceRef(logical.id(), version.id());
                        String token = gunToken(asset.id(), ref);
                        gunReplacements.put(token, new TaczGun(asset.id(), ref, Optional.empty(), Optional.empty(),
                                1, TaczGun.FireMode.SEMI, false, 0, OptionalInt.empty(), OptionalInt.empty()));
                        TextContent label = new TextContent.Message("blockoffensive.editor.workbench.weapon_choice", List.of(
                                new TextContent.NestedArgument(BoObjectLabels.itemName(asset.id())),
                                new TextContent.LiteralArgument(String.format(Locale.ROOT, "%02d", ordinals.merge(asset.id(), 1, Integer::sum))),
                                new TextContent.NestedArgument(BoDocumentEditor.message(version.id().equals(logical.currentVersion()) ? "version_current" : "version_retained"))));
                        gunLabels.put(token, label);
                        options.add(new Choice(token, label));
                    }));
        }
        choices = List.copyOf(options);
    }

    boolean supports(ObjectGraph graph, ObjectNode node) {
        ObjectType<?> declaration = types.get(node.value().typeId());
        return ITEM.equals(node.valueRole()) && declaration != null && declaration.valueType().isInstance(node.value().content()) && graph.nodes().stream().noneMatch(child -> child.parent().equals(Optional.of(node.id())));
    }

    List<Field> fields(ObjectNode node) {
        requireContext();
        List<Field> result = new ArrayList<>();
        result.add(new Field("item", BoDocumentEditor.message("field.item"), Kind.CHOICE, token(node),
                BoDocumentEditor.message("unit.item_replace"), choices(node)));
        BasicItem item = basic(node);
        if (item != null) {
            result.add(BoDocumentEditor.field("count", Kind.INTEGER, Integer.toString(item.count())));
            if (item.damage().isPresent()) result.add(BoDocumentEditor.field("damage", Kind.INTEGER, Integer.toString(item.damage().getAsInt())));
        } else result.addAll(BoWeaponItemEditor.fields(node));
        return List.copyOf(result);
    }

    ObjectNode apply(ObjectNode node, String property, String raw) {
        requireContext();
        if (property.equals("item")) {
            // Only a currently offered command is accepted, including a repeated selection.
            if (choices(node).stream().noneMatch(choice -> choice.raw().equals(raw))) throw new IllegalArgumentException("item choice");
            if (raw.equals(token(node))) return node;
            if (raw.equals(MapDomainValues.EMPTY_ITEM.toString())) return catalog.capture(node.id(), node.parent(), node.role(),
                    MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE);
            LrMelee melee = meleeReplacements.get(raw);
            if (melee != null) {
                if (node.value().content() instanceof LrMelee current && node.value().typeId().equals(WeaponItemValues.LR_MELEE) && current.weaponId().equals(melee.weaponId()) && current.weaponResource().equals(melee.weaponResource())) return node;
                return catalog.capture(node.id(), node.parent(), node.role(), WeaponItemValues.LR_MELEE, LrMelee.class, melee);
            }
            TaczGun gun = gunReplacements.get(raw);
            if (gun != null) {
                if (node.value().content() instanceof TaczGun current && node.value().typeId().equals(WeaponItemValues.TACZ_GUN) && current.gunId().equals(gun.gunId()) && current.gunResource().equals(gun.gunResource())) return node;
                return catalog.capture(node.id(), node.parent(), node.role(), WeaponItemValues.TACZ_GUN, TaczGun.class, gun);
            }
            return catalog.capture(node.id(), node.parent(), node.role(), replacementTypes.get(raw), BasicItem.class, replacements.get(raw));
        }
        BasicItem item = basic(node);
        if (item == null) return BoWeaponItemEditor.apply(catalog, node, property, raw);
        BasicItem next = switch (property) {
            case "count" -> new BasicItem(item.itemId(), BoDocumentEditor.integer(raw), item.damage());
            case "damage" -> {
                if (item.damage().isEmpty()) throw new IllegalArgumentException("damage profile");
                yield new BasicItem(item.itemId(), item.count(), OptionalInt.of(BoDocumentEditor.integer(raw)));
            }
            default -> throw new IllegalArgumentException("item field");
        };
        if (item.equals(next)) return node;
        return catalog.capture(node.id(), node.parent(), node.role(), node.value().typeId(), BasicItem.class, next);
    }

    private void requireContext() {
        if (resources != null) resources.requireRegistry(registry);
    }

    private BasicItem basic(ObjectNode node) {
        BasicItemType profile = profiles.get(node.value().typeId());
        if (profile == null || !(node.value().content() instanceof BasicItem item)) return null;
        return profile.snapshot(item);
    }

    private String token(ObjectNode node) {
        BasicItem item = basic(node);
        if (item != null) return node.value().typeId() + "|" + item.itemId();
        return BoWeaponItemEditor.token(node);
    }

    private List<Choice> choices(ObjectNode node) {
        var retained = BoWeaponItemEditor.retainedChoice(node);
        if (retained.isEmpty()) return choices;
        if (choices.size() >= 8192) throw BoDocumentEditor.invalid("item/choices");
        List<Choice> result = new ArrayList<>(choices.size() + 1);
        TextContent label = node.value().content() instanceof LrMelee melee && melee.weaponId().equals(LrBuiltinAssetFormat.KARAMBIT) ? meleeLabels.get(melee.weaponResource()) : null;
        if (node.value().typeId().equals(WeaponItemValues.TACZ_GUN) && node.value().content() instanceof TaczGun gun)
            label = gunLabels.get(gunToken(gun.gunId(), gun.gunResource()));
        result.add(label == null ? retained.get() : new Choice(retained.get().raw(),
                new TextContent.Message("blockoffensive.editor.workbench.item_keep_version",
                        List.of(new TextContent.NestedArgument(label)))));
        result.addAll(choices);
        return List.copyOf(result);
    }

    private static String gunToken(EditorId id, ResourceRef ref) {
        return WeaponItemValues.TACZ_GUN + "|" + id + "|" + ref.resourceId() + "|" + ref.versionId();
    }
}
