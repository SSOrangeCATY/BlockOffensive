package net.ptcrys.blockoffensive.editor.examples;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoItemValues;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConversion;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionKind;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.core.resources.LogicalResource;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceCatalog;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceContent;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceContentValidators;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducerSpec;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducers;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceRef;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceStorageBridge;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceVersion;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.session.SessionRejection;
import net.ptcrys.fpsmatch.editor.core.storage.BlobRef;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.types.DocumentTypes;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemContext;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemResourceKey;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.LrMelee;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.TaczGun;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.WeaponItemValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Full captured CS structure with explicitly synthetic assets, never a real TACZ asset import. */
public final class BoWeaponProfilesSmoke {
    private static final String TACZ = "1.1.7-hotfix";
    private static final String LISTENER = "changeItem_minecraft_apple";
    private static final EditorId SYNTHETIC = id("weaponsmoke:synthetic_producer");
    private static final EditorId NOTICE = id("fpsmatch:weapons/numeric_normalization");
    private static final UUID SEED = uuid(1);

    private BoWeaponProfilesSmoke() { }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 1) throw new IllegalArgumentException("Expected captured fixture directory");
        Path fixture = Path.of(arguments[0]);
        byte[] definition = Files.readAllBytes(fixture.resolve("CSGameMaps/test.json"));
        byte[] cfg = Files.readAllBytes(fixture.resolve("CSGameMaps/test.cfg"));
        byte[] listener = Files.readAllBytes(fixture.resolve("ListenerModule/" + LISTENER + ".json"));
        List<Captured> weapons = new ArrayList<>();
        collect(ExactJson.parse(new String(definition, StandardCharsets.UTF_8)).toJson(), "", weapons);
        require(weapons.stream().filter(Captured::gun).count() == 7 && weapons.size() == 9,
                "complete captured CS has seven guns and two melee occurrences");
        Path temporary = Files.createTempDirectory("bo-weapon-profiles-synthetic-");
        Path directory = temporary.resolve("full-cs-project");
        Path archive = temporary.resolve("snapshot.zip");
        Path received = temporary.resolve("independent-directory");
        UUID documentId = uuid(2);
        ObjectGraph original;
        ObjectGraph edited;
        UUID itemId;
        UUID savedCommit;
        byte[] savedBytes;
        Synthetic assets;
        ExtensionRegistry registry = registry(true, TACZ, true);
        try (LocalProjectStore store = LocalProjectStore.create(directory)) {
            assets = synthetic(store, weapons);
            for (LegacyItemResourceKey key : assets.selections().keySet()) {
                Map<LegacyItemResourceKey, ResourceRef> missing = new LinkedHashMap<>(assets.selections());
                missing.remove(key);
                var rejected = convert(registry, definition, cfg, listener, LegacyItemContext.from(assets.catalog(), missing));
                require(!rejected.convertible() && rejected.graph().isEmpty(), "any missing selected binding refuses whole graph");
                assertSource(rejected, definition, cfg, listener);
            }
            var result = convert(registry, definition, cfg, listener,
                    LegacyItemContext.from(assets.catalog(), assets.selections()));
            require(result.convertible(), "full original CS converts with explicit synthetic assets: " + result.problems());
            assertSource(result, definition, cfg, listener);
            assertWarnings(result, weapons);
            original = result.graph().orElseThrow();
            require(original.nodes().stream().filter(n -> n.value().typeId().equals(BoMapValues.SLOT)).count() == 50,
                    "all 50 original CS shop slots retained");
            require(original.nodes().stream().filter(n -> n.value().content() instanceof TaczGun).count() == 7
                    && original.nodes().stream().filter(n -> n.value().content() instanceof LrMelee).count() == 2,
                    "seven typed guns and two typed melee values");
            require(original.nodes().stream().filter(n -> n.role().equals(id("fpsmatch:kit"))).count() == 5,
                    "all five original start-kit items retained");
            // Decode each exact original occurrence through the public adapter and actual current codec.
            ObjectCatalog catalog = ObjectCatalog.activate(registry);
            List<String> expectedWeapons = new ArrayList<>();
            for (Captured weapon : weapons) {
                EditorId type = weapon.gun() ? WeaponItemValues.TACZ_GUN : WeaponItemValues.LR_MELEE;
                var encoding = registry.find(LegacyItems.KIND, type).orElseThrow().convert(
                        ExactJson.freeze(weapon.item()), LegacyItemContext.from(assets.catalog(), assets.selections())).orElseThrow();
                expectedWeapons.add(java.util.HexFormat.of().formatHex(encoding.bytes()));
            }
            List<String> actualWeapons = original.nodes().stream()
                    .filter(n -> n.value().content() instanceof TaczGun || n.value().content() instanceof LrMelee)
                    .map(n -> java.util.HexFormat.of().formatHex(n.value().encoding())).sorted().toList();
            require(actualWeapons.equals(expectedWeapons.stream().sorted().toList()), "all original weapon fields and occurrences retained");
            ObjectNode first = original.nodes().stream().filter(n -> n.value().content() instanceof TaczGun).findFirst().orElseThrow();
            itemId = first.id();
            edited = edit(catalog, original, itemId);
            Map<UUID, ProjectState.Entry> staged = ResourceStorageBridge.stage(store, assets.catalog(), Set.copyOf(assets.selections().values()));
            store.commit(null, uuid(3), new ProjectState(uuid(4), "Full CS with SYNTHETIC weapon assets",
                    Map.of("editor:resources", "1", SYNTHETIC.toString(), "1"), Map.of(), staged, null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 8)) {
                require(!session.protectedMode(), "synthetic asset project opens");
                var document = session.createWithValue(documentId, BoMapValues.CS_DOCUMENT, ObjectGraph.class,
                        "Original full CS structure / synthetic assets", original);
                document.edit(document.view().token(), new TextContent.Message("example.bo.weapon.ammo_edit", List.of()),
                        graph -> edit(catalog, graph, itemId));
                assertGraph(document.view().content(), edited);
                document.undo(document.view().token());
                assertGraph(document.view().content(), original);
                document.redo(document.view().token());
                assertGraph(document.view().content(), edited);
                savedCommit = session.enqueueSave(access.prepareValidated(session.captureSave(Set.of(documentId)), () -> false));
                var dispatch = session.dispatchSave().orElseThrow();
                require(dispatch.problems().isEmpty(), "actual codec dependency closure");
                var job = dispatch.job().orElseThrow();
                SaveResult saved = access.publish(job);
                require(saved.outcome() == SaveResult.Outcome.CONFIRMED && session.completeSave(job, saved), "save confirmed");
            }
            savedBytes = access.read().documentBytes(documentId);
            require(TACZ.equals(store.load().state().modules().get(WeaponItemValues.TACZ_RUNTIME.toString())),
                    "saved closure records declared TACZ runtime independently of integration version");
        }
        try (LocalProjectStore store = LocalProjectStore.open(directory)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            ExtensionRegistry freshRegistry = registry(true, TACZ, false);
            try (ProjectSession fresh = ProjectSession.open(access, access.readValidated(freshRegistry, () -> false), freshRegistry, 8)) {
                assertReopened(store, fresh, documentId, edited, savedBytes, assets);
            }
            assertProtected(store, registry(false, TACZ, false), documentId, savedCommit, savedBytes, "missing synthetic resource producer");
            assertProtected(store, registry(true, "different-tacz-runtime", false), documentId, savedCommit, savedBytes, "TACZ runtime version mismatch");
            store.exportSnapshot(archive);
        }
        LocalProjectStore.importSnapshot(archive, received);
        try (LocalProjectStore store = LocalProjectStore.open(received)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            ExtensionRegistry independentRegistry = registry(true, TACZ, false);
            try (ProjectSession independent = ProjectSession.open(access, access.readValidated(independentRegistry, () -> false), independentRegistry, 8)) {
                assertReopened(store, independent, documentId, edited, savedBytes, assets);
            }
        }
        require(Arrays.equals(definition, Files.readAllBytes(fixture.resolve("CSGameMaps/test.json")))
                && Arrays.equals(cfg, Files.readAllBytes(fixture.resolve("CSGameMaps/test.cfg")))
                && Arrays.equals(listener, Files.readAllBytes(fixture.resolve("ListenerModule/" + LISTENER + ".json"))),
                "all captured source files remain byte-identical");
        System.out.println("BO_WEAPON_PROFILES_PASS complete CS/50 slots/5 kit items/7 guns/2 melee; seven typed located warnings; missing binding refused; ammo edit/undo/redo/save; no-legacy fresh reopen; synthetic v1 locked/current v2; producer/runtime protection; ZIP independent directory");
        System.out.println("Explicit SYNTHETIC bytes/catalog/producer only. No real TACZ asset closure/importer, MC/NBT backend, world install or gameplay acceptance.");
        System.out.println("Temporary projects retained: " + temporary);
    }

    private static BoLegacyDocumentConversion convert(ExtensionRegistry registry, byte[] definition,
            byte[] cfg, byte[] listener, LegacyItemContext context) {
        return BoLegacyDocumentConverter.convert(registry, Holder.CS_GAME_MAPS, definition, cfg,
                Map.of(LISTENER, listener), SEED, context);
    }

    private static void assertSource(BoLegacyDocumentConversion result, byte[] definition, byte[] cfg, byte[] listener) {
        require(Arrays.equals(definition, result.source().orElseThrow().definitionBytes())
                && Arrays.equals(cfg, result.source().orElseThrow().cfgBytes().orElseThrow())
                && Arrays.equals(listener, result.listenerDefinitions().get(LISTENER)), "original definition/CFG/listener bytes retained");
    }

    private static void assertWarnings(BoLegacyDocumentConversion result, List<Captured> weapons) {
        List<Problem> warnings = result.problems().stream().filter(p -> p.severity() == Problem.Severity.WARNING).toList();
        require(warnings.size() == 7, "exactly seven WARNING diagnostics");
        Set<String> targets = new LinkedHashSet<>();
        for (Captured weapon : weapons) if (weapon.gun()) {
            String target = weapon.pointer() + "#weapons:/tag";
            targets.add(target);
            Problem warning = warnings.stream().filter(p -> p.target().equals(target)).findFirst().orElseThrow();
            require(warning.code().equals(NOTICE) && warning.message() instanceof TextContent.Message, "typed numeric normalization warning");
            TextContent.Message message = (TextContent.Message) warning.message();
            JsonObject tag = weapon.item().getAsJsonObject("tag");
            int integers = 1 + (tag.has("DummyAmmo") ? 1 : 0) + (tag.has("MaxDummyAmmo") ? 1 : 0);
            require(message.arguments().size() == 2
                    && message.arguments().get(0) instanceof TextContent.LiteralArgument
                    && ((TextContent.LiteralArgument) message.arguments().get(0)).value().equals(tag.get("GunId").getAsString())
                    && message.arguments().get(1) instanceof TextContent.NumberArgument
                    && ((TextContent.NumberArgument) message.arguments().get(1)).value().intValueExact() == integers,
                    "warning retains exact GunId and normalized int field count");
        }
        require(targets.equals(new LinkedHashSet<>(warnings.stream().map(Problem::target).toList())), "rebased original item pointers");
    }

    private record Captured(String pointer, JsonObject item, boolean gun) { }
    private static void collect(JsonElement value, String path, List<Captured> found) {
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (object.has("id") && object.get("id").isJsonPrimitive()) {
                String type = object.get("id").getAsString();
                if (type.equals("tacz:modern_kinetic_gun") || type.equals("lrtactical:melee"))
                    found.add(new Captured(path, object, type.equals("tacz:modern_kinetic_gun")));
            }
            for (var entry : object.entrySet()) collect(entry.getValue(), path + "/"
                    + entry.getKey().replace("~", "~0").replace("/", "~1"), found);
        } else if (value.isJsonArray()) {
            for (int i = 0; i < value.getAsJsonArray().size(); i++) collect(value.getAsJsonArray().get(i), path + "/" + i, found);
        }
    }

    private record Synthetic(ResourceCatalog catalog, Map<LegacyItemResourceKey, ResourceRef> selections) { }
    private static Synthetic synthetic(LocalProjectStore store, List<Captured> weapons) throws IOException {
        Map<UUID, LogicalResource> resources = new LinkedHashMap<>();
        Map<UUID, ResourceVersion> versions = new LinkedHashMap<>();
        Map<UUID, ProjectState.Entry> bytes = new LinkedHashMap<>();
        Map<LegacyItemResourceKey, ResourceRef> choices = new LinkedHashMap<>();
        for (Captured item : weapons) {
            EditorId asset = id(item.item().getAsJsonObject("tag").get(item.gun() ? "GunId" : "MeleeWeaponId").getAsString());
            EditorId kind = item.gun() ? WeaponItemValues.TACZ_GUN_ASSET : WeaponItemValues.LR_MELEE_ASSET;
            EditorId profile = item.gun() ? WeaponItemValues.TACZ_GUN : WeaponItemValues.LR_MELEE;
            LegacyItemResourceKey key = new LegacyItemResourceKey(profile, kind, asset);
            if (choices.containsKey(key)) continue;
            int offset = 100 + choices.size() * 5;
            UUID resource = uuid(offset), v1 = uuid(offset + 1), v2 = uuid(offset + 2);
            UUID bytes1 = uuid(offset + 3), bytes2 = uuid(offset + 4);
            EditorId importer = item.gun() ? WeaponItemValues.TACZ_IMPORTER : WeaponItemValues.LR_IMPORTER;
            resources.put(resource, new LogicalResource(resource, kind, "SYNTHETIC metadata only " + asset, v2));
            versions.put(v1, new ResourceVersion(v1, resource, importer, "1", Map.of("assetId", asset.toString()), bytes1, Set.of(), Set.of()));
            versions.put(v2, new ResourceVersion(v2, resource, importer, "2", Map.of("assetId", asset.toString()), bytes2, Set.of(), Set.of()));
            bytes.put(bytes1, entry(store, bytes1, "SYNTHETIC v1 " + asset));
            bytes.put(bytes2, entry(store, bytes2, "SYNTHETIC v2 " + asset));
            choices.put(key, new ResourceRef(resource, v1));
        }
        return new Synthetic(new ResourceCatalog(resources, versions, bytes), Map.copyOf(choices));
    }

    private static ProjectState.Entry entry(LocalProjectStore store, UUID entryId, String value) throws IOException {
        return new ProjectState.Entry(entryId, SYNTHETIC.toString(), "weaponsmoke:synthetic_bytes", "weaponsmoke:raw", 1,
                value, store.stage(BlobRef.Kind.ASSET, value.getBytes(StandardCharsets.UTF_8)), Set.of(), Set.of());
    }

    private static ExtensionRegistry registry(boolean producer, String taczVersion, boolean legacy) {
        ApiVersion api = new ApiVersion(1, 0);
        ExtensionRegistryBuilder builder = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND);
        builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "1");
        MapDomainValues.register(builder, "1");
        BoMapValues.register(builder, "1");
        BasicItemModules.registerVanilla(builder, "1", "1.20.1");
        BasicItemModules.registerFpsMatch(builder, "1");
        BasicItemModules.registerCsGrenades(builder, "1", "1.20.1-1.5.2");
        BoItemValues.register(builder, "1");
        WeaponItemValues.registerTacz(builder, "1", taczVersion);
        WeaponItemValues.registerLrTactical(builder, "1", "0.4.3");
        builder.addModule(new ModuleSpec(id("editor:resources"), "1", api, Set.of(), Set.of()));
        builder.addModule(new ModuleSpec(SYNTHETIC, "1", api, Set.of(), Set.of()));
        if (producer) for (EditorId importer : List.of(WeaponItemValues.TACZ_IMPORTER, WeaponItemValues.LR_IMPORTER)) {
            builder.add(ResourceProducers.KIND, new Contribution(new ContributionKey(ResourceProducers.KIND.id(), importer),
                    SYNTHETIC, Contribution.Side.COMMON, Set.of()), new ResourceProducerSpec(Set.of("1", "2")));
            builder.add(ResourceContentValidators.KIND,
                    new Contribution(new ContributionKey(ResourceContentValidators.KIND.id(), importer),
                            SYNTHETIC, Contribution.Side.COMMON, Set.of()), BoWeaponProfilesSmoke::validateSynthetic);
        }
        ExtensionRegistry registered = builder.freeze();
        require(registered.metadata().problems().isEmpty(), "unified public modules register without conflicts");
        if (legacy) return registered;
        // A fresh public registry keeps real current implementations and deliberately has no adapters.
        ExtensionRegistryBuilder current = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        for (ModuleSpec module : registered.metadata().modules().values()) current.addModule(module);
        current.define(LegacyItems.KIND);
        copy(registered, current, ValueTypes.KIND);
        copy(registered, current, DocumentTypes.KIND);
        copy(registered, current, ResourceProducers.KIND);
        copy(registered, current, ResourceContentValidators.KIND);
        ExtensionRegistry result = current.freeze();
        require(result.entries(LegacyItems.KIND).isEmpty() && result.metadata().problems().isEmpty(), "fresh current registry has no legacy adapters");
        return result;
    }

    /** Only the tiny SYNTHETIC v1/v2 assetId format emitted above, with no real pack or script execution. */
    private static List<Problem> validateSynthetic(ResourceVersion version, ResourceContent content) throws IOException {
        content.checkCancelled();
        boolean gun = version.importer().equals(WeaponItemValues.TACZ_IMPORTER);
        boolean melee = version.importer().equals(WeaponItemValues.LR_IMPORTER);
        EditorId kind = gun ? WeaponItemValues.TACZ_GUN_ASSET : WeaponItemValues.LR_MELEE_ASSET;
        String asset = version.settings().get("assetId");
        ProjectState.Entry entry = version.sourceEntry() == null ? null : content.byteEntries().get(version.sourceEntry());
        if (!(gun || melee) || !Set.of("1", "2").contains(version.importerVersion())
                || !kind.equals(content.resourceTypes().get(version.resourceId()))
                || !version.settings().keySet().equals(Set.of("assetId")) || asset == null || asset.length() > 321
                || !asset.matches("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,256}")
                || !version.dependencyVersions().isEmpty() || !version.outputEntries().isEmpty()
                || entry == null || !entry.ownerModule().equals(SYNTHETIC.toString())
                || !entry.typeId().equals("weaponsmoke:synthetic_bytes") || !entry.codecId().equals("weaponsmoke:raw")
                || entry.schemaVersion() != 1 || entry.content().kind() != BlobRef.Kind.ASSET
                || !entry.documentDependencies().isEmpty() || !entry.assetDependencies().isEmpty()) {
            return invalidSynthetic(version);
        }
        byte[] expected = ("SYNTHETIC v" + version.importerVersion() + " " + asset).getBytes(StandardCharsets.UTF_8);
        // ASCII asset ids are bounded above; refuse declared length before any copy or allocation of content.
        if (expected.length > 4096 || entry.content().size() != expected.length) return invalidSynthetic(version);
        int[] position = {0};
        boolean[] equal = {true};
        content.copyContent(entry.id(), new OutputStream() {
            @Override public void write(int value) {
                if (position[0] >= expected.length) equal[0] = false;
                else {
                    if ((value & 255) != (expected[position[0]] & 255)) equal[0] = false;
                    position[0]++;
                }
            }
        });
        content.checkCancelled();
        return equal[0] && position[0] == expected.length ? List.of() : invalidSynthetic(version);
    }

    private static List<Problem> invalidSynthetic(ResourceVersion version) {
        return List.of(new Problem(Problem.Severity.ERROR, id("weaponsmoke:invalid_synthetic_resource"),
                version.id().toString(), new TextContent.Literal("Invalid synthetic weapon-profile resource.")));
    }

    private static <T> void copy(ExtensionRegistry source, ExtensionRegistryBuilder target, ExtensionKind<T> kind) {
        target.define(kind);
        source.entries(kind).forEach((key, implementation) -> target.add(kind,
                source.metadata().contributions().get(new ContributionKey(kind.id(), key)), implementation));
    }

    private static ObjectGraph edit(ObjectCatalog catalog, ObjectGraph graph, UUID itemId) {
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        for (int i = 0; i < nodes.size(); i++) if (nodes.get(i).id().equals(itemId)) {
            ObjectNode node = nodes.get(i);
            TaczGun gun = (TaczGun) node.value().content();
            nodes.set(i, catalog.capture(node.id(), node.parent(), node.role(), WeaponItemValues.TACZ_GUN, TaczGun.class,
                    new TaczGun(gun.gunId(), gun.gunResource(), gun.displayId(), gun.displayResource(), gun.count(),
                            gun.fireMode(), gun.bulletInBarrel(), Math.addExact(gun.ammoCount(), 1), gun.dummyAmmo(), gun.maxDummyAmmo())));
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static void assertGraph(ObjectGraph actual, ObjectGraph expected) {
        require(actual.rootId().equals(expected.rootId()) && actual.nodes().size() == expected.nodes().size(), "complete graph shape retained");
        for (int i = 0; i < expected.nodes().size(); i++) {
            ObjectNode a = actual.nodes().get(i), e = expected.nodes().get(i);
            require(a.id().equals(e.id()) && a.parent().equals(e.parent()) && a.role().equals(e.role())
                    && a.valueRole().equals(e.valueRole()) && a.references().equals(e.references())
                    && a.value().typeId().equals(e.value().typeId()) && a.value().codecId().equals(e.value().codecId())
                    && a.value().schemaVersion() == e.value().schemaVersion()
                    && Arrays.equals(a.value().encoding(), e.value().encoding())
                    && a.value().dependencies().equals(e.value().dependencies()),
                    "every node identity/order/position/reference/type/payload/dependency retained, including CFG/listener");
        }
    }

    private static void assertReopened(LocalProjectStore store, ProjectSession session, UUID document,
            ObjectGraph expected, byte[] savedBytes, Synthetic assets) throws IOException {
        require(!session.protectedMode(), "fresh store/current registry opens without legacy adapters");
        assertGraph(session.find(document, ObjectGraph.class).orElseThrow().view().content(), expected);
        require(Arrays.equals(savedBytes, session.source().documentBytes(document)), "saved document bytes retained");
        Set<UUID> dependencies = new LinkedHashSet<>();
        ResourceCatalog catalog = session.source().resources().orElseThrow();
        for (var selection : assets.selections().entrySet()) {
            ResourceRef ref = selection.getValue();
            dependencies.add(ref.resourceId());
            dependencies.add(ref.versionId());
            ResourceVersion v1 = catalog.versions().get(ref.versionId());
            EditorId importer = selection.getKey().provider().equals(WeaponItemValues.TACZ_GUN)
                    ? WeaponItemValues.TACZ_IMPORTER : WeaponItemValues.LR_IMPORTER;
            require(catalog.resources().get(ref.resourceId()).type().equals(selection.getKey().kind())
                    && v1.importer().equals(importer) && v1.importerVersion().equals("1")
                    && v1.settings().get("assetId").equals(selection.getKey().asset().toString()),
                    "locked v1 metadata retained");
            require(!catalog.resources().get(ref.resourceId()).currentVersion().equals(ref.versionId()), "catalog current remains v2");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            store.copyContent(catalog.byteEntries().get(v1.sourceEntry()).content(), bytes);
            require(Arrays.equals(bytes.toByteArray(), ("SYNTHETIC v1 " + selection.getKey().asset()).getBytes(StandardCharsets.UTF_8)),
                    "independent selected v1 synthetic bytes authenticated");
        }
        require(session.source().saved().state().documents().get(document).assetDependencies().equals(dependencies), "document locks exact selected v1 refs");
    }

    private static void assertProtected(LocalProjectStore store, ExtensionRegistry registry, UUID document,
            UUID head, byte[] bytes, String reason) throws Exception {
        LocalProjectAccess access = new LocalProjectAccess(store);
        try (ProjectSession session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 8)) {
            require(session.protectedMode(), reason + " protects entire project");
            boolean rejected = false;
            try { session.captureSave(Set.of(document)); } catch (SessionRejection expected) { rejected = true; }
            require(rejected && store.load().commitId().equals(head) && Arrays.equals(bytes, access.read().documentBytes(document)),
                    reason + " refuses save and preserves head/document bytes");
        }
    }

    private static UUID uuid(long value) { return new UUID(0x713430736d6f6b65L, value); }
    private static EditorId id(String value) { return EditorId.parse(value); }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
