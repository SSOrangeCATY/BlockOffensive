package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoder;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoding;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeAdapter;
import net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeAdapters;
import net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeInput;
import net.ptcrys.fpsmatch.editor.core.types.DocumentTypes;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;

import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Prepares immutable DM compatibility data without acquiring a world or installing a map. */
public final class BoDmSavedRuntimeAdapter
                                           implements SavedRuntimeAdapter<ObjectGraph, BoDmRuntimeEncoding> {

    public static final EditorId ID = EditorId.parse("blockoffensive:csdm_runtime_1_20_1");
    private final ExtensionRegistry registry;

    public BoDmSavedRuntimeAdapter() {
        this.registry = null;
    }

    private BoDmSavedRuntimeAdapter(ExtensionRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /** Registration only describes the contribution; native activation happens in prepare. */
    public static void register(ExtensionRegistryBuilder builder) {
        builder.define(SavedRuntimeAdapters.KIND);
        builder.add(SavedRuntimeAdapters.KIND, new Contribution(
                new ContributionKey(SavedRuntimeAdapters.KIND.id(), ID), BoMapValues.MODULE,
                Contribution.Side.COMMON, Set.of(
                        new ContributionKey(DocumentTypes.KIND.id(), BoMapValues.DM_DOCUMENT))),
                new BoDmSavedRuntimeAdapter());
    }

    @Override
    public EditorId documentType() {
        return BoMapValues.DM_DOCUMENT;
    }

    @Override
    public Class<ObjectGraph> inputType() {
        return ObjectGraph.class;
    }

    @Override
    public Class<BoDmRuntimeEncoding> resultType() {
        return BoDmRuntimeEncoding.class;
    }

    @Override
    public BoDmSavedRuntimeAdapter bind(ExtensionRegistry registry) {
        return new BoDmSavedRuntimeAdapter(registry);
    }

    @Override
    public BoDmRuntimeEncoding prepare(SavedRuntimeInput<ObjectGraph> input,
                                       BooleanSupplier cancelled) throws IOException {
        if (registry == null) throw BoRuntimePreparationMessages.unbound();
        return BoNativeRuntimePreparation.prepare(registry, input, cancelled,
                (graph, nativeItems) -> BoDmRuntimeEncoder.encode(registry, graph, nativeItems));
    }
}
