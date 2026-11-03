package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.item.NativeItemCatalog;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceValidationCancelledException;
import net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeInput;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

/** Shared bounded native-item capture with synchronous cancellation and exact failure identity. */
final class BoNativeRuntimePreparation {

    private static final EditorId ITEM_ROLE = EditorId.parse("fpsmatch:item");

    private BoNativeRuntimePreparation() {}

    static <T> T prepare(ExtensionRegistry registry, SavedRuntimeInput<ObjectGraph> input,
                         BooleanSupplier cancelled,
                         BiFunction<ObjectGraph, Map<UUID, ExactJson.FrozenJson>, T> encoder) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation cancellation = new Cancellation(Objects.requireNonNull(cancelled, "cancelled"));
        cancellation.check();
        ObjectGraph graph = input.content();
        Map<UUID, ObjectNode> items = new TreeMap<>();
        for (ObjectNode node : graph.nodes()) {
            cancellation.check();
            if (!ITEM_ROLE.equals(node.valueRole())) continue;
            if (items.size() >= ObjectGraphCodec.MAX_OBJECTS) {
                throw BoRuntimePreparationMessages.itemLimit();
            }
            if (items.putIfAbsent(node.id(), node) != null) {
                throw BoRuntimePreparationMessages.duplicateItem(node.id());
            }
        }
        Map<UUID, ExactJson.FrozenJson> nativeItems = new TreeMap<>();
        int remaining = ExactJson.MAX_UTF8_BYTES;
        cancellation.check();
        try (NativeItemCatalog catalog = NativeItemCatalog.activate(registry, ITEM_ROLE)) {
            for (Map.Entry<UUID, ObjectNode> item : items.entrySet()) {
                cancellation.check();
                ExactJson.FrozenJson encoded;
                try {
                    encoded = catalog.encodePersistent(item.getValue(), cancellation);
                } catch (RuntimeException | Error failure) {
                    cancellation.rethrowNative(failure);
                    throw failure;
                }
                cancellation.check();
                if (encoded.utf8Size() > remaining) {
                    throw BoRuntimePreparationMessages.itemBytes();
                }
                remaining -= encoded.utf8Size();
                nativeItems.put(item.getKey(), encoded);
            }
            cancellation.check();
        }
        cancellation.check();
        T result = encoder.apply(graph, nativeItems);
        cancellation.check();
        return result;
    }

    /** NativeItemCatalog wraps callback failures, so preserve their original identity here. */
    private static final class Cancellation implements BooleanSupplier {

        private final BooleanSupplier supplied;
        private boolean seen;
        private Throwable callbackFailure;

        Cancellation(BooleanSupplier supplied) {
            this.supplied = supplied;
        }

        @Override
        public boolean getAsBoolean() {
            if (seen) return true;
            try {
                seen = supplied.getAsBoolean();
                return seen;
            } catch (RuntimeException | Error failure) {
                if (callbackFailure == null) callbackFailure = failure;
                throw failure;
            }
        }

        void check() throws ResourceValidationCancelledException {
            if (getAsBoolean()) throw new ResourceValidationCancelledException();
        }

        void rethrowNative(Throwable failure) throws ResourceValidationCancelledException {
            if (callbackFailure != null) {
                if (failure != callbackFailure) {
                    for (Throwable cleanup : failure.getSuppressed()) {
                        if (cleanup == callbackFailure || cleanup == failure) continue;
                        boolean present = false;
                        for (Throwable retained : callbackFailure.getSuppressed()) {
                            if (retained == cleanup) {
                                present = true;
                                break;
                            }
                        }
                        if (!present) callbackFailure.addSuppressed(cleanup);
                    }
                }
                if (callbackFailure instanceof RuntimeException original) throw original;
                throw (Error) callbackFailure;
            }
            if (seen) {
                ResourceValidationCancelledException cancellation = new ResourceValidationCancelledException();
                cancellation.addSuppressed(failure);
                throw cancellation;
            }
        }
    }
}
