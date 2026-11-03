package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.DocumentType;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/** Immutable per-registry binding. No runtime map constructors or global registries are used. */
public final class BoMapDocumentType implements DocumentType<ObjectGraph> {

    private final Holder holder;
    private final ObjectCatalog catalog;
    private final ObjectGraphCodec codec;

    public BoMapDocumentType(Holder holder) {
        this(holder, null);
    }

    private BoMapDocumentType(Holder holder, ObjectCatalog catalog) {
        this.holder = Objects.requireNonNull(holder);
        this.catalog = catalog;
        this.codec = catalog == null ? null : new ObjectGraphCodec(catalog);
    }

    @Override
    public BoMapDocumentType bind(ExtensionRegistry registry) {
        return new BoMapDocumentType(holder, ObjectCatalog.activate(Objects.requireNonNull(registry)));
    }

    @Override
    public Class<ObjectGraph> valueType() {
        return ObjectGraph.class;
    }

    @Override
    public EditorId codecId() {
        return EditorId.parse("blockoffensive:map_graph");
    }

    @Override
    public int schemaVersion() {
        return 1;
    }

    @Override
    public Set<Integer> readableSchemas() {
        return Set.of(1);
    }

    @Override
    public ObjectGraph snapshot(ObjectGraph graph) {
        bound();
        ObjectGraph snapshot = codec.snapshot(graph);
        BoMapRules.validate(snapshot, holder);
        return snapshot;
    }

    @Override
    public List<Problem> validate(ObjectGraph graph) {
        bound();
        List<Problem> problems = codec.validate(graph);
        if (problems.stream().anyMatch(problem -> problem.severity() == Problem.Severity.ERROR)) {
            throw new DocumentCodecException(problems);
        }
        BoMapRules.validate(graph, holder);
        return problems;
    }

    @Override
    public byte[] encode(ObjectGraph graph) {
        validate(graph);
        return codec.encode(graph);
    }

    @Override
    public ObjectGraph decode(int schema, byte[] bytes) {
        bound();
        if (schema != 1) {
            throw BoDocumentCodec.error("unsupported_schema", "document",
                    new TextContent.NumberArgument(BigDecimal.valueOf(schema)));
        }
        ObjectGraph graph = codec.decode(bytes);
        BoMapRules.validate(graph, holder);
        return graph;
    }

    @Override
    public DocumentDependencies dependencies(ObjectGraph graph) {
        validate(graph);
        return codec.dependencies(graph);
    }

    @Override
    public ObjectGraph create() {
        bound();
        List<ObjectNode> nodes = new ArrayList<>();
        UUID root = id(1);
        EditorId dimension = EditorId.parse("minecraft:overworld");
        BoMapRoot rootValue = new BoMapRoot(holder, "new_map", dimension,
                OptionalInt.empty(), BoSettingsCodec.defaults(holder));
        nodes.add(catalog.capture(root, Optional.empty(), EditorId.parse("blockoffensive:root"),
                BoMapValues.ROOT, BoMapRoot.class, rootValue));
        IntPosition zero = new IntPosition(0, 0, 0);
        add(nodes, 2, root, "fpsmatch:boundary", SpatialValues.AREA, MapArea.class,
                new MapArea(dimension, new BoxCorners(zero, zero)));

        long next = 3;
        UUID t = null;
        for (String name : List.of("ct", "t", "spectator")) {
            UUID team = id(next);
            add(nodes, next++, root, "blockoffensive:team", MapDomainValues.TEAM,
                    MapTeam.class, new MapTeam(name));
            if (name.equals("t")) t = team;
            if (name.equals("spectator")) continue;

            UUID shop = id(next);
            add(nodes, next++, team, "fpsmatch:shop", MapDomainValues.SHOP, MapShop.class,
                    new MapShop(name, holder == Holder.CS_GAME_MAPS ? 800 : -1));
            for (String category : List.of("equipment", "pistol", "mid_rank", "rifle", "throwable")) {
                for (int i = 0; i < 5; i++) {
                    UUID slot = id(next);
                    BoShopSlot slotValue = new BoShopSlot(EditorId.parse("blockoffensive:" + category),
                            0, 1, -1, List.of());
                    add(nodes, next++, shop, "blockoffensive:slot", BoMapValues.SLOT,
                            BoShopSlot.class, slotValue);
                    add(nodes, next++, slot, "fpsmatch:slot_item", MapDomainValues.EMPTY_ITEM,
                            EmptyItem.class, EmptyItem.INSTANCE);
                }
            }
        }
        if (holder == Holder.CS_GAME_MAPS) {
            add(nodes, next, root, "blockoffensive:demolition", BoMapValues.DEMOLITION,
                    BoDemolition.class, new BoDemolition(t));
        }
        return snapshot(new ObjectGraph(root, nodes));
    }

    private <T> void add(List<ObjectNode> nodes, long id, UUID parent, String role,
                         EditorId type, Class<T> clazz, T value) {
        nodes.add(catalog.capture(id(id), Optional.of(parent), EditorId.parse(role),
                type, clazz, value));
    }

    private static UUID id(long value) {
        return new UUID(0, value);
    }

    private void bound() {
        if (codec == null) BoDocumentCodec.graph("document", "unbound_document_type");
    }
}
