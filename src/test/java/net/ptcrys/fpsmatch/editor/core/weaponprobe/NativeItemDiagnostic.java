package net.ptcrys.fpsmatch.editor.core.weaponprobe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.tacz.guns.api.item.IGun;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.core.resources.LogicalResource;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceCatalog;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceRef;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceVersion;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.FPSMatch;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemContext;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemEncoding;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemResourceKey;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.LrMelee;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.LrMeleeType;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.TaczGun;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.TaczGunType;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.WeaponItemValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Q41 measurement harness, deliberately separate from any production item backend. */
final class NativeItemDiagnostic {
    private static final Path FIXTURE = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q29/fixture");
    private static final String GUN_ITEM = "tacz:modern_kinetic_gun";
    private static final String MELEE_ITEM = "lrtactical:melee";

    private NativeItemDiagnostic() { }

    static void run() throws IOException {
        String supplied = System.getProperty("q41.probe.fixtureDir");
        require(supplied != null, "missing fixed fixture directory property");
        Path directory = Path.of(supplied).toRealPath();
        require(directory.equals(FIXTURE.toRealPath()), "fixture directory is not fixed Q29 copy");
        Path source = directory.resolve("CSGameMaps/test.json").toRealPath();
        require(source.startsWith(directory), "source escaped fixed fixture directory");
        require(Files.size(source) <= ExactJson.MAX_UTF8_BYTES, "fixture byte budget");
        byte[] original = Files.readAllBytes(source);
        String json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(original)).toString();
        JsonElement definition = ExactJson.parse(json).toJson();
        List<Occurrence> occurrences = new ArrayList<>();
        collect(definition, "", occurrences);
        require(occurrences.size() == 9, "exactly nine weapon occurrences");
        long guns = occurrences.stream().filter(Occurrence::gun).count();
        require(guns == 7, "exactly seven guns and two melee");
        Set<String> gunIds = new HashSet<>();
        Set<String> meleeIds = new HashSet<>();
        for (Occurrence occurrence : occurrences) {
            JsonObject item = occurrence.item();
            require(item.has("Count") && item.has("tag") && item.get("tag").isJsonObject(),
                    occurrence.pointer() + " original Count/tag");
            JsonObject tag = item.getAsJsonObject("tag");
            (occurrence.gun() ? gunIds : meleeIds).add(tag.get(occurrence.gun() ? "GunId" : "MeleeWeaponId").getAsString());
        }
        require(gunIds.size() == 5 && meleeIds.size() == 1, "five gun IDs and one melee ID");
        ExtensionRegistry registry = actualRegistry();
        Object gunContribution = registry.find(ValueTypes.KIND, WeaponItemValues.TACZ_GUN).orElseThrow();
        Object meleeContribution = registry.find(ValueTypes.KIND, WeaponItemValues.LR_MELEE).orElseThrow();
        require(gunContribution instanceof TaczGunType, "actual registered TaczGunType");
        require(meleeContribution instanceof LrMeleeType, "actual registered LrMeleeType");
        TaczGunType gunType = (TaczGunType) gunContribution;
        LrMeleeType meleeType = (LrMeleeType) meleeContribution;
        require(registry.find(LegacyItems.KIND, WeaponItemValues.TACZ_GUN).orElseThrow() == gunType,
                "gun adapter and value share actual registry instance");
        require(registry.find(LegacyItems.KIND, WeaponItemValues.LR_MELEE).orElseThrow() == meleeType,
                "melee adapter and value share actual registry instance");
        LegacyItemContext context = syntheticContext(occurrences);
        System.out.println("Q41_SYNTHETIC_METADATA_ONLY sourceEntry=null byteEntries=0 producers=0 stage=false projectSave=false");
        for (Occurrence occurrence : occurrences) {
            ExactJson.FrozenJson frozen = ExactJson.freeze(occurrence.item());
            LegacyItemEncoding encoding = (occurrence.gun() ? gunType.convert(frozen, context)
                    : meleeType.convert(frozen, context)).orElseThrow(() ->
                    new IllegalStateException("Q41 strict adapter rejected " + occurrence.pointer()));
            require(encoding.typeId().equals(occurrence.gun() ? gunType.typeId() : meleeType.typeId()), "encoding type");
            require(encoding.codecId().equals(occurrence.gun() ? gunType.codecId() : meleeType.codecId())
                    && encoding.schema() == 1, "encoding codec/schema");
            TaczGun gun = occurrence.gun() ? gunType.decode(encoding.schema(), encoding.bytes()) : null;
            LrMelee melee = occurrence.gun() ? null : meleeType.decode(encoding.schema(), encoding.bytes());
            checkNotices(occurrence, encoding, gun);
            Item item = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(occurrence.gun() ? GUN_ITEM : MELEE_ITEM));
            require(item != null && item != Items.AIR, "non-AIR actual registry item");
            require(occurrence.gun() ? item instanceof IGun : item instanceof IMeleeWeapon, "actual item interface");
            ItemStack old = ItemStack.CODEC.parse(JsonOps.INSTANCE, occurrence.item()).getOrThrow(false,
                    error -> { throw new IllegalStateException("Q41 old CODEC failed: " + error); });
            require(!old.isEmpty() && old.getItem() == item, "old CODEC actual registry identity");
            measure(occurrence, "old_codec", old);
            CompoundTag normalizedTag = normalizedTag(gun, melee);
            ItemStack normalized = new ItemStack(item, occurrence.gun() ? gun.count() : melee.count());
            normalized.setTag(normalizedTag.copy());
            checkNormalized(normalized, item, normalizedTag, gun, melee);
            measure(occurrence, "normalized", normalized);
            CompoundTag saved = normalized.save(new CompoundTag());
            ItemStack restored = ItemStack.of(saved);
            checkNormalized(restored, item, normalizedTag, gun, melee);
            measure(occurrence, "normalized_nbt_roundtrip", restored);
            require(saved.equals(restored.save(new CompoundTag())), "saved NBT roundtrip equality");
            require(frozen.equals(ExactJson.freeze(occurrence.item())), "occurrence JSON unchanged");
        }
        require(Arrays.equals(original, Files.readAllBytes(source)), "source bytes unchanged");
        System.out.println("Q41_NATIVE_ITEM_NORMALIZATION_PASS occurrences=9 guns=7 melee=2 warnings=7 sourceBytesUnchanged=true scope=title_item_nbt_only resourceIndexReadiness=unverified gameplay=unverified");
    }

    private static ExtensionRegistry actualRegistry() {
        FPSMatch fpsmatch = (FPSMatch) ModList.get().getModContainerById(FPSMatch.MODID).orElseThrow().getMod();
        ExtensionRegistry registry = fpsmatch.editorRegistry();
        require(registry.metadata().problems().isEmpty(), "actual unified registry diagnostics");
        String fpsVersion = version("fpsmatch");
        String taczVersion = version("tacz");
        String lrVersion = version("lrtactical");
        require(taczVersion.equals("1.1.7-hotfix") && lrVersion.equals("0.4.3"), "declared external versions");
        require(registry.metadata().modules().get(WeaponItemValues.TACZ_RUNTIME).buildVersion().equals(taczVersion), "TACZ runtime fingerprint");
        require(registry.metadata().modules().get(WeaponItemValues.LR_RUNTIME).buildVersion().equals(lrVersion), "LR runtime fingerprint");
        require(registry.metadata().modules().get(WeaponItemValues.TACZ_MODULE).buildVersion().equals(fpsVersion), "TACZ integration fingerprint");
        require(registry.metadata().modules().get(WeaponItemValues.LR_MODULE).buildVersion().equals(fpsVersion), "LR integration fingerprint");
        System.out.println("Q41_ACTUAL_HOST fpsVersion=" + fpsVersion + " boVersion=" + version("blockoffensive")
                + " taczVersion=" + taczVersion + " lrVersion=" + lrVersion + " registry=FPSMatch.editorRegistry");
        return registry;
    }

    private static String version(String id) {
        return ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion().toString();
    }

    private static void collect(JsonElement value, String pointer, List<Occurrence> result) {
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            JsonElement id = object.get("id");
            if (id != null && id.isJsonPrimitive() && id.getAsJsonPrimitive().isString()) {
                if (GUN_ITEM.equals(id.getAsString())) result.add(new Occurrence(pointer, object, true));
                if (MELEE_ITEM.equals(id.getAsString())) result.add(new Occurrence(pointer, object, false));
            }
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                collect(entry.getValue(), pointer + "/" + entry.getKey().replace("~", "~0").replace("/", "~1"), result);
            }
        } else if (value.isJsonArray()) {
            for (int i = 0; i < value.getAsJsonArray().size(); i++) collect(value.getAsJsonArray().get(i), pointer + "/" + i, result);
        }
    }

    private static LegacyItemContext syntheticContext(List<Occurrence> occurrences) {
        Map<UUID, LogicalResource> resources = new LinkedHashMap<>();
        Map<UUID, ResourceVersion> versions = new LinkedHashMap<>();
        Map<LegacyItemResourceKey, ResourceRef> choices = new LinkedHashMap<>();
        for (Occurrence occurrence : occurrences) {
            JsonObject tag = occurrence.item().getAsJsonObject("tag");
            EditorId profile = occurrence.gun() ? WeaponItemValues.TACZ_GUN : WeaponItemValues.LR_MELEE;
            EditorId importer = occurrence.gun() ? WeaponItemValues.TACZ_IMPORTER : WeaponItemValues.LR_IMPORTER;
            addSynthetic(resources, versions, choices, profile,
                    occurrence.gun() ? WeaponItemValues.TACZ_GUN_ASSET : WeaponItemValues.LR_MELEE_ASSET,
                    importer, tag.get(occurrence.gun() ? "GunId" : "MeleeWeaponId").getAsString());
            String display = occurrence.gun() ? "GunDisplayId" : "DisplayId";
            if (tag.has(display) && !(occurrence.gun() && tag.get(display).getAsString().equals("tacz:default"))) {
                addSynthetic(resources, versions, choices, profile,
                        occurrence.gun() ? WeaponItemValues.TACZ_DISPLAY_ASSET : WeaponItemValues.LR_DISPLAY_ASSET,
                        importer, tag.get(display).getAsString());
            }
        }
        return LegacyItemContext.from(new ResourceCatalog(resources, versions, Map.of()), choices);
    }

    private static void addSynthetic(Map<UUID, LogicalResource> resources, Map<UUID, ResourceVersion> versions,
                                     Map<LegacyItemResourceKey, ResourceRef> choices, EditorId profile,
                                     EditorId kind, EditorId importer, String assetId) {
        LegacyItemResourceKey key = new LegacyItemResourceKey(profile, kind, EditorId.parse(assetId));
        if (choices.containsKey(key)) return;
        UUID resource = UUID.nameUUIDFromBytes(("q41:synthetic:resource:" + profile + ":" + kind + ":" + assetId).getBytes(StandardCharsets.UTF_8));
        UUID version = UUID.nameUUIDFromBytes(("q41:synthetic:version:" + resource).getBytes(StandardCharsets.UTF_8));
        resources.put(resource, new LogicalResource(resource, kind, "Q41 synthetic metadata only", version));
        versions.put(version, new ResourceVersion(version, resource, importer, "1", Map.of("assetId", assetId), null, Set.of(), Set.of()));
        choices.put(key, new ResourceRef(resource, version));
    }

    private static void checkNotices(Occurrence occurrence, LegacyItemEncoding encoding, TaczGun gun) {
        if (!occurrence.gun()) {
            require(encoding.notices().isEmpty(), "melee has no normalization warning");
            return;
        }
        require(encoding.notices().size() == 1, "one gun normalization warning");
        Problem notice = encoding.notices().get(0);
        require(notice.severity() == Problem.Severity.WARNING
                && notice.code().equals(EditorId.parse("fpsmatch:weapons/numeric_normalization"))
                && notice.target().equals("weapons:/tag"), "typed normalization notice");
        require(notice.message() instanceof TextContent.Message, "typed notice message");
        TextContent.Message message = (TextContent.Message) notice.message();
        int fields = 1 + (gun.dummyAmmo().isPresent() ? 1 : 0) + (gun.maxDummyAmmo().isPresent() ? 1 : 0);
        require(message.key().equals("fpsmatch.editor.weapons.numeric_normalization")
                && message.arguments().equals(List.of(new TextContent.LiteralArgument(gun.gunId().toString()),
                        new TextContent.NumberArgument(BigDecimal.valueOf(fields)))), "notice arguments");
        System.out.println("Q41_TYPED_WARNING pointer=" + occurrence.pointer() + " notice=" + notice);
    }

    private static CompoundTag normalizedTag(TaczGun gun, LrMelee melee) {
        CompoundTag tag = new CompoundTag();
        if (gun != null) {
            tag.put("GunId", StringTag.valueOf(gun.gunId().toString()));
            tag.put("GunFireMode", StringTag.valueOf(gun.fireMode().name()));
            tag.put("HasBulletInBarrel", ByteTag.valueOf((byte) (gun.bulletInBarrel() ? 1 : 0)));
            tag.put("GunCurrentAmmoCount", IntTag.valueOf(gun.ammoCount()));
            gun.dummyAmmo().ifPresent(value -> tag.put("DummyAmmo", IntTag.valueOf(value)));
            gun.maxDummyAmmo().ifPresent(value -> tag.put("MaxDummyAmmo", IntTag.valueOf(value)));
            gun.displayId().ifPresent(value -> tag.put("GunDisplayId", StringTag.valueOf(value.toString())));
        } else {
            tag.put("MeleeWeaponId", StringTag.valueOf(melee.weaponId().toString()));
            tag.put("Damage", IntTag.valueOf(melee.damage()));
            melee.displayId().ifPresent(value -> tag.put("DisplayId", StringTag.valueOf(value.toString())));
        }
        return tag;
    }

    private static void checkNormalized(ItemStack stack, Item item, CompoundTag expected, TaczGun gun, LrMelee melee) {
        require(!stack.isEmpty() && stack.getItem() == item, "normalized actual item");
        require(stack.getCount() == (gun != null ? gun.count() : melee.count()), "normalized count");
        require(expected.equals(stack.getTag()), "normalized exact NBT fields, types and values");
        if (gun != null) {
            IGun access = (IGun) item;
            require(access.getGunId(stack).toString().equals(gun.gunId().toString()), "normalized gun ID getter");
            require(access.getGunDisplayId(stack).toString().equals(gun.displayId().map(Object::toString).orElse("tacz:default")), "normalized gun display getter");
            require(access.getFireMode(stack).name().equals(gun.fireMode().name()), "normalized fire mode getter");
            require(access.hasBulletInBarrel(stack) == gun.bulletInBarrel(), "normalized barrel getter");
            require(access.getCurrentAmmoCount(stack) == gun.ammoCount(), "normalized ammo getter");
            require(access.useDummyAmmo(stack) == gun.dummyAmmo().isPresent()
                    && access.getDummyAmmoAmount(stack) == gun.dummyAmmo().orElse(0), "normalized dummy presence/amount getters");
            require(access.hasMaxDummyAmmo(stack) == gun.maxDummyAmmo().isPresent()
                    && access.getMaxDummyAmmoAmount(stack) == gun.maxDummyAmmo().orElse(0), "normalized max dummy presence/amount getters");
        } else {
            IMeleeWeapon access = (IMeleeWeapon) item;
            require(access.getId(stack).toString().equals(melee.weaponId().toString()), "normalized melee ID getter");
            require(access.getDisplayId(stack).toString().equals(melee.displayId().orElse(melee.weaponId()).toString()), "normalized melee display getter");
            require(stack.getDamageValue() == melee.damage(), "normalized damage getter");
        }
        require(expected.equals(stack.getTag()), "getters did not change normalized fields");
    }

    private static void measure(Occurrence occurrence, String path, ItemStack stack) {
        CompoundTag before = stack.getTag();
        require(before != null, "decoded tag present before getters");
        CompoundTag snapshot = before.copy();
        JsonObject record = new JsonObject();
        record.addProperty("pointer", occurrence.pointer());
        record.addProperty("path", path);
        record.add("original", occurrence.item().deepCopy());
        record.add("originalTag", occurrence.item().get("tag").deepCopy());
        record.addProperty("itemClass", stack.getItem().getClass().getName());
        record.addProperty("count", stack.getCount());
        record.addProperty("tagBeforeGetters", snapshot.toString());
        JsonObject types = new JsonObject();
        for (String key : new TreeSet<>(snapshot.getAllKeys())) {
            Tag value = snapshot.get(key);
            JsonObject type = new JsonObject();
            type.addProperty("id", value.getId());
            type.addProperty("class", value.getClass().getSimpleName());
            type.addProperty("value", value.toString());
            types.add(key, type);
        }
        record.add("tagTypes", types);
        JsonObject getters = new JsonObject();
        if (occurrence.gun()) {
            IGun gun = (IGun) stack.getItem();
            getters.addProperty("gunId", gun.getGunId(stack).toString());
            getters.addProperty("displayId", gun.getGunDisplayId(stack).toString());
            getters.addProperty("fireMode", gun.getFireMode(stack).name());
            getters.addProperty("bulletInBarrel", gun.hasBulletInBarrel(stack));
            getters.addProperty("ammoCount", gun.getCurrentAmmoCount(stack));
            getters.addProperty("useDummyAmmo", gun.useDummyAmmo(stack));
            getters.addProperty("dummyAmmo", gun.getDummyAmmoAmount(stack));
            getters.addProperty("hasMaxDummyAmmo", gun.hasMaxDummyAmmo(stack));
            getters.addProperty("maxDummyAmmo", gun.getMaxDummyAmmoAmount(stack));
        } else {
            IMeleeWeapon melee = (IMeleeWeapon) stack.getItem();
            getters.addProperty("weaponId", melee.getId(stack).toString());
            getters.addProperty("displayId", melee.getDisplayId(stack).toString());
            getters.addProperty("damage", stack.getDamageValue());
        }
        record.add("actualGetters", getters);
        record.addProperty("tagAfterGetters", String.valueOf(stack.getTag()));
        record.addProperty("gettersChangedTag", !snapshot.equals(stack.getTag()));
        record.addProperty("savedNbt", stack.save(new CompoundTag()).toString());
        System.out.println("Q41_NATIVE_ITEM_OBSERVATION " + record);
    }

    private static void require(boolean condition, String label) {
        if (!condition) throw new IllegalStateException("Q41 verification failed: " + label);
    }

    private record Occurrence(String pointer, JsonObject item, boolean gun) { }
}
