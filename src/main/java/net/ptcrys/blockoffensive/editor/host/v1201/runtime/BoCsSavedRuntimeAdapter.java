package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.runtime.BoCsRuntimeEncoder;
import net.ptcrys.blockoffensive.editor.runtime.BoCsRuntimeEncoding;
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

/** Prepares immutable CS compatibility data without acquiring a world or installing a map. */
public final class BoCsSavedRuntimeAdapter
                                           implements SavedRuntimeAdapter<ObjectGraph, BoCsRuntimeEncoding> {

    public static final EditorId ID = EditorId.parse("blockoffensive:cs_runtime_1_20_1");
    private final ExtensionRegistry registry;

    public BoCsSavedRuntimeAdapter() {
        this.registry = null;
    }

    private BoCsSavedRuntimeAdapter(ExtensionRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /** Registration only describes the contribution; native activation happens in prepare. */
    public static void register(ExtensionRegistryBuilder builder) {
        builder.define(SavedRuntimeAdapters.KIND);
        builder.add(SavedRuntimeAdapters.KIND, new Contribution(
                new ContributionKey(SavedRuntimeAdapters.KIND.id(), ID), BoMapValues.MODULE,
                Contribution.Side.COMMON, Set.of(
                        new ContributionKey(DocumentTypes.KIND.id(), BoMapValues.CS_DOCUMENT))),
                new BoCsSavedRuntimeAdapter());
    }

    @Override
    public EditorId documentType() {
        return BoMapValues.CS_DOCUMENT;
    }

    @Override
    public Class<ObjectGraph> inputType() {
        return ObjectGraph.class;
    }

    @Override
    public Class<BoCsRuntimeEncoding> resultType() {
        return BoCsRuntimeEncoding.class;
    }

    @Override
    public BoCsSavedRuntimeAdapter bind(ExtensionRegistry registry) {
        return new BoCsSavedRuntimeAdapter(registry);
    }

    @Override
    public BoCsRuntimeEncoding prepare(SavedRuntimeInput<ObjectGraph> input,
                                       BooleanSupplier cancelled) throws IOException {
        if (registry == null) throw BoRuntimePreparationMessages.unbound(ID);
        return BoNativeRuntimePreparation.prepare(registry, input, cancelled,
                (graph, nativeItems) -> BoCsRuntimeEncoder.encode(registry, graph, nativeItems));
    }
}
