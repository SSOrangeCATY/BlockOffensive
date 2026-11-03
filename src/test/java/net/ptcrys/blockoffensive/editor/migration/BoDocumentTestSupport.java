package net.ptcrys.blockoffensive.editor.migration;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import net.ptcrys.blockoffensive.editor.document.BoMapDocumentType;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Shared test assembly; uses the same real public registrations as consumers. */
public final class BoDocumentTestSupport {
    private BoDocumentTestSupport() { }
    public static EditorId id(String id) { return EditorId.parse(id); }
    public static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    public static ExtensionRegistryBuilder builder() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        SpatialValues.register(builder, "test");
        MapDomainValues.register(builder, "test");
        BoMapValues.register(builder, "test");
        return builder;
    }
    public static ExtensionRegistry registry() { return builder().freeze(); }
    public static BoMapDocumentType document(ExtensionRegistry registry, Holder holder) {
        return new BoMapDocumentType(holder).bind(registry);
    }
    public static Contribution contribution(EditorId kind, EditorId type) {
        return new Contribution(new ContributionKey(kind, type), id("test:provider"), Contribution.Side.COMMON, Set.of());
    }
    public static void providerModule(ExtensionRegistryBuilder builder) {
        builder.addModule(new ModuleSpec(id("test:provider"), "1", new ApiVersion(1, 0), Set.of(), Set.of()));
    }
    public static List<ObjectNode> nodes(ObjectGraph graph, String role) {
        return graph.nodes().stream().filter(n -> n.role().equals(id(role))).toList();
    }
    public static JsonObject json(byte[] bytes) {
        return ExactJson.parse(new String(bytes, StandardCharsets.UTF_8)).toJson().getAsJsonObject();
    }
    public static byte[] fixture(String relative) {
        try (var stream = BoDocumentTestSupport.class.getResourceAsStream("/migration/q29/" + relative)) {
            if (stream == null) throw new AssertionError("Missing checked-in fixture " + relative);
            return stream.readAllBytes();
        } catch (IOException failure) { throw new AssertionError(failure); }
    }
}
