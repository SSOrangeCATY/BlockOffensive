package net.ptcrys.fpsmatch.editor.core.nativejsonprobe;

import com.mojang.serialization.JsonOps;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.item.NativeItemCatalog;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.item.NativeItemException;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.item.NativeItemFactories;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.item.NativeItemFactory;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItem;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Real Forge/MC operations on the title owner; fixtures are trusted Java contributions. */
public final class NativeItemJsonChecks {
    private static final EditorId OWNER = id("native_json_probe:third_party");
    private static final EditorId TYPE = id("native_json_probe:item");
    private static final EditorId CODEC = id("native_json_probe:item_codec");
    private static final EditorId ROLE = id("fpsmatch:item");
    private static final EditorId POSITION = id("native_json_probe:slot");
    private static final Capability<ProbeCap> CAPABILITY = CapabilityManager.get(new CapabilityToken<>() { });
    private NativeItemJsonChecks() { }

    static void register(ExtensionRegistryBuilder builder) {
        publish(builder, value -> new ItemStack(Items.DIAMOND, value.count()));
    }

    private static void publish(ExtensionRegistryBuilder builder, Function<ProbeValue, ItemStack> factory) {
        builder.define(ValueTypes.KIND);
        builder.addModule(new ModuleSpec(OWNER, "1.0.0", new ApiVersion(1, 0), Set.of(), Set.of()));
        builder.add(ValueTypes.KIND, new Contribution(new ContributionKey(ValueTypes.KIND.id(), TYPE),
                OWNER, Contribution.Side.COMMON, Set.of()), new ProbeType());
        NativeItemFactories.register(builder, TYPE, OWNER, new NativeItemFactory<>(ProbeValue.class, false, factory));
    }

    static Map<String, Object> run(ExtensionRegistry actual) throws Exception {
        Map<String, Object> report = new LinkedHashMap<>();
        List<String> checks = new ArrayList<>();
        CompoundTag emptyBefore = ItemStack.EMPTY.save(new CompoundTag()).copy();
        ObjectCatalog objects = ObjectCatalog.activate(actual);
        ObjectNode empty = objects.capture(UUID.randomUUID(), Optional.empty(), POSITION,
                MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE);
        ObjectNode normal = objects.capture(UUID.randomUUID(), Optional.empty(), POSITION,
                BasicItemModules.VANILLA_ITEM, BasicItem.class,
                new BasicItem(id("minecraft:diamond"), 3, OptionalInt.empty()));
        ObjectNode third = node(objects, 7);
        byte[] sourceBytes = third.value().encoding();
        try (NativeItemCatalog catalog = NativeItemCatalog.activate(actual, ROLE)) {
            require(third.value().owner().equals(OWNER), "actual registered third-party owner");
            ExactJson.FrozenJson emptyJson = catalog.encode(empty, () -> false);
            ExactJson.FrozenJson normalJson = catalog.encode(normal, () -> false);
            ExactJson.FrozenJson thirdJson = catalog.encode(third, () -> false);
            report.put("actualRegistry", Map.of("empty", emptyJson.toJson(), "normal", normalJson.toJson(),
                    "thirdParty", thirdJson.toJson(), "thirdPartyOwner", OWNER.toString()));
            assertJson(emptyJson, Items.AIR, 0);
            assertJson(normalJson, Items.DIAMOND, 3);
            assertJson(thirdJson, Items.DIAMOND, 7);
            require(Arrays.equals(sourceBytes, third.value().encoding())
                    && third.value().content().equals(new ProbeValue(7)), "pure value encoding unchanged");
        }
        checks.add("actual_registry_empty_normal_no_tag_third_party_full_codec_roundtrip");
        smallInt(checks, report);
        invalidJson(checks);
        capabilityLoss(checks, report);
        lifecycle(checks);
        cleanup(checks, report);
        require(emptyBefore.equals(ItemStack.EMPTY.save(new CompoundTag())) && ItemStack.EMPTY.isEmpty()
                && ItemStack.EMPTY.getCount() == 0 && ItemStack.EMPTY.getTag() == null,
                "global EMPTY native state unchanged");
        checks.add("global_empty_native_body_unchanged");
        report.put("globalEmptyEvidence", "native_body_unchanged; production_identity_skip_reviewed; no_dynamic_invalidation_counter");
        report.put("checks", List.copyOf(checks));
        return report;
    }

    private static void assertJson(ExactJson.FrozenJson json, net.minecraft.world.item.Item item, int count) {
        ItemStack parsed = ItemStack.CODEC.parse(JsonOps.INSTANCE, json.toJson()).getOrThrow(false, ignored -> { });
        try {
            require(parsed.getItem() == item && parsed.getCount() == count && parsed.getTag() == null,
                    "real codec native observations");
        } finally { if (parsed != ItemStack.EMPTY) parsed.invalidateCaps(); }
    }

    private static void smallInt(List<String> checks, Map<String, Object> report) {
        ItemStack source = new ItemStack(Items.DIAMOND, 2);
        source.getOrCreateTag().put("q53_small_int", IntTag.valueOf(7));
        CompoundTag before = source.save(new CompoundTag()).copy();
        var encoded = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, source).getOrThrow(false, ignored -> { });
        ItemStack parsed = ItemStack.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow(false, ignored -> { });
        try {
            require(source.getTag().get("q53_small_int").getId() == 3
                    && parsed.getTag().get("q53_small_int").getId() == 1,
                    "actual JsonOps narrows IntTag seven to ByteTag");
            report.put("numericLoss", Map.of("sourceTagId", 3, "parsedTagId", 1, "json", encoded));
        } finally { if (parsed != ItemStack.EMPTY) parsed.invalidateCaps(); }
        ExtensionRegistry registry = isolated(value -> source);
        try (NativeItemCatalog catalog = NativeItemCatalog.activate(registry, ROLE)) {
            ObjectNode node = node(ObjectCatalog.activate(registry), 2);
            failure(() -> catalog.encode(node, () -> false), "roundtrip_changed", true);
            require(before.equals(source.save(new CompoundTag())), "numeric rejection preserves borrowed stack");
        }
        checks.add("actual_small_int_tag_loss_typed_roundtrip_rejection");
    }

    private static void invalidJson(List<String> checks) {
        ItemStack source = new ItemStack(Items.DIAMOND, 2);
        source.getOrCreateTag().putString("q53_invalid_unicode", Character.toString((char) 0xD800));
        CompoundTag before = source.save(new CompoundTag()).copy();
        ExtensionRegistry registry = isolated(value -> source);
        ObjectNode node = node(ObjectCatalog.activate(registry), 2);
        try (NativeItemCatalog catalog = NativeItemCatalog.activate(registry, ROLE)) {
            failure(() -> catalog.encode(node, () -> false), "codec_failed", true);
            require(before.equals(source.save(new CompoundTag())), "codec rejection preserves borrowed tag");
            source.setTag(null);
            catalog.encode(node, () -> false);
        }
        checks.add("real_codec_json_unicode_rejection_typed_codec_failed_and_recovery");
    }

    private static void capabilityLoss(List<String> checks, Map<String, Object> report) {
        try (CapabilityScope scope = new CapabilityScope()) {
            ItemStack source = new ItemStack(Items.EMERALD, 2);
            scope.borrowed = source;
            ProbeCap sourceCap = scope.cap(source);
            sourceCap.state = 7;
            CompoundTag before = source.save(new CompoundTag()).copy();
            require(before.getCompound("ForgeCaps").getCompound("native_json_probe:state").getInt("value") == 7,
                    "real ForgeCaps serialized seven");
            ItemStack copy = source.copy();
            ItemStack parsed = null;
            try {
                require(scope.cap(copy).state == 7, "real ItemStack.copy preserves serialized capability");
                var json = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, copy).getOrThrow(false, ignored -> { });
                parsed = ItemStack.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(false, ignored -> { });
                require(scope.cap(parsed).state == 0, "real JSON codec parse capability defaults zero");
                report.put("forgeCapsLoss", Map.of("source", before.toString(), "copiedState", scope.cap(copy).state,
                        "parsedState", scope.cap(parsed).state, "json", json,
                        "sourceClass", source.getClass().getName(), "copyClass", copy.getClass().getName()));
            } finally {
                copy.invalidateCaps();
                if (parsed != null && parsed != ItemStack.EMPTY) parsed.invalidateCaps();
            }
            scope.resetObservations();
            ExtensionRegistry registry = isolated(value -> source);
            try (NativeItemCatalog catalog = NativeItemCatalog.activate(registry, ROLE)) {
                ObjectNode node = node(ObjectCatalog.activate(registry), 2);
                failure(() -> catalog.encode(node, () -> false), "roundtrip_changed", true);
                require(scope.invalidated.size() == 2 && !scope.invalidated.contains(source)
                        && !scope.invalidated.contains(ItemStack.EMPTY), "both owned real capability stacks invalidated");
                require(scope.cap(source).state == 7 && before.equals(source.save(new CompoundTag())),
                        "borrowed real capability remains valid and unchanged");
            }
        }
        checks.add("real_forge_serializable_capability_copy_seven_parse_zero_rejected");
        checks.add("temporary_capability_listener_removed_and_flag_cleared_in_finally");
    }

    private static void lifecycle(List<String> checks) throws Exception {
        AtomicInteger factories = new AtomicInteger();
        ExtensionRegistry registry = isolated(value -> { factories.incrementAndGet(); return new ItemStack(Items.DIAMOND, 2); });
        ObjectNode node = node(ObjectCatalog.activate(registry), 2);
        try (NativeItemCatalog catalog = NativeItemCatalog.activate(registry, ROLE)) {
            failure(() -> catalog.encode(node, () -> true), "cancelled", false);
            require(factories.get() == 0, "entry cancel precedes factory");
            AtomicInteger checkpoint = new AtomicInteger();
            failure(() -> catalog.encode(node, () -> checkpoint.incrementAndGet() == 6), "cancelled", true);
            require(checkpoint.get() == 6, "cancel after actual codec encode");
            RuntimeException callback = new IllegalStateException("Q53 callback");
            NativeItemException thrown = failure(() -> catalog.encode(node, () -> { throw callback; }), "factory_failed", true);
            require(thrown.getCause() == callback, "supplier runtime cause retained");
            NativeItemException reentry = failure(() -> catalog.encode(node, () -> {
                catalog.encode(node, () -> false); return false;
            }), "factory_failed", true);
            require(reentry.getCause() instanceof NativeItemException nested
                    && nested.problem().code().equals(id("editor:native_items/busy")), "reentry busy retained as cause");
            AssertionError fatal = new AssertionError("Q53 supplier fatal");
            try { catalog.encode(node, () -> { throw fatal; }); throw new AssertionError("Error expected"); }
            catch (AssertionError observed) { require(observed == fatal, "supplier Error identity propagates"); }
            AtomicReference<Throwable> workerFailure = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    failure(() -> catalog.encode(node, () -> false), "wrong_thread", false);
                    failure(catalog::close, "wrong_thread", false);
                } catch (Throwable failure) { workerFailure.set(failure); }
            }, "q53-native-json-wrong-owner");
            worker.setDaemon(true);
            try {
                worker.start(); worker.join(5000);
                require(!worker.isAlive(), "wrong-owner worker finished");
                if (workerFailure.get() != null) throw new AssertionError("wrong-owner verification", workerFailure.get());
            } finally { if (worker.isAlive()) { worker.interrupt(); worker.join(1000); } }
            require(catalog.encode(node, () -> false).toJson().isJsonObject(), "failures release busy and owner stays usable");
        }
        NativeItemCatalog closing = NativeItemCatalog.activate(registry, ROLE);
        try {
            failure(() -> closing.encode(node, () -> { closing.close(); return true; }), "closed", false);
            failure(() -> closing.encode(node, () -> false), "closed", false);
        } finally { closing.close(); }
        checks.add("wrong_thread_reentry_cancel_entry_and_encoding_supplier_error_close_and_recovery");
    }

    private static void cleanup(List<String> checks, Map<String, Object> report) {
        try (CapabilityScope scope = new CapabilityScope()) {
            ItemStack source = new ItemStack(Items.EMERALD, 2);
            scope.borrowed = source;
            // Leave source capabilities lazy: the codec body starts without persisted ForgeCaps.
            // Cleanup gathers the real provider, which then refuses serialization after invalidation.
            CompoundTag before = source.save(new CompoundTag()).copy();
            ExtensionRegistry registry = isolated(value -> source);
            ObjectNode node = node(ObjectCatalog.activate(registry), 2);
            try (NativeItemCatalog catalog = NativeItemCatalog.activate(registry, ROLE)) {
                AtomicInteger checkpoint = new AtomicInteger();
                failure(() -> catalog.encode(node, () -> checkpoint.incrementAndGet() == 4), "cancelled", true);
                require(checkpoint.get() == 4 && scope.invalidated.size() == 1,
                        "post-copy construction cancellation cleans owned identity");
                scope.resetObservations();
                AtomicBoolean cleanupCancelled = new AtomicBoolean();
                scope.afterInvalidate = () -> cleanupCancelled.set(true);
                failure(() -> catalog.encode(node, cleanupCancelled::get), "cancelled", true);
                scope.afterInvalidate = () -> { };
                require(scope.invalidated.size() == 2, "post-cleanup cancellation refuses return");
                scope.resetObservations();
                AtomicInteger cleanupReentries = new AtomicInteger();
                scope.afterInvalidate = () -> {
                    failure(() -> catalog.encode(node, () -> false), "busy", false);
                    cleanupReentries.incrementAndGet();
                };
                catalog.encode(node, () -> false);
                require(cleanupReentries.get() == 2, "busy covers both cleanup callbacks");
                scope.afterInvalidate = () -> { };
                scope.resetObservations();
                scope.errorFirst = true;
                try { catalog.encode(node, () -> false); throw new AssertionError("cleanup Error expected"); }
                catch (AssertionError observed) {
                    require(observed == scope.cleanupError && scope.invalidated.size() == 2,
                            "cleanup Error identity propagates after both attempts");
                }
                scope.resetObservations();
                scope.failFirst = true;
                NativeItemException cleanup = failure(() -> catalog.encode(node, () -> false), "cleanup_failed", true);
                require(cleanup.getCause() == scope.cleanupFailure && scope.invalidated.size() == 2,
                        "first cleanup failure still attempts second native stack");
                scope.resetObservations();
                scope.failFirst = true;
                checkpoint.set(0);
                NativeItemException cancelled = failure(() -> catalog.encode(node,
                        () -> checkpoint.incrementAndGet() == 8), "cancelled", true);
                require(cancelled.getSuppressed().length == 1 && cancelled.getSuppressed()[0] == scope.cleanupFailure
                        && scope.invalidated.size() == 2, "primary failure retains cleanup failure and attempts both");
                scope.resetObservations();
                catalog.encode(node, () -> false);
                require(scope.invalidated.size() == 2 && scope.invalidated.stream().distinct().count() == 2,
                        "fresh call succeeds after cleanup failure, owned identities each invalidated once");
                require(!scope.invalidated.contains(source) && !scope.invalidated.contains(ItemStack.EMPTY)
                        && !scope.providers.containsKey(source) && before.equals(source.save(new CompoundTag())),
                        "borrowed stack never invalidated or changed");
                report.put("cleanup", Map.of("recoveredOwnedInvalidations", scope.invalidated.size(),
                        "borrowedInvalidated", false, "globalEmptyAmongObservedOwnedInvalidations", false));
            }
            scope.resetObservations();
            NativeItemCatalog closing = NativeItemCatalog.activate(registry, ROLE);
            try {
                AtomicInteger checkpoint = new AtomicInteger();
                failure(() -> closing.encode(node, () -> {
                    if (checkpoint.incrementAndGet() == 4) closing.close(); return false;
                }), "closed", false);
                require(scope.invalidated.size() == 1, "post-copy close still cleans owned stack");
            } finally { closing.close(); }
            scope.resetObservations();
            NativeItemCatalog cleanupClose = NativeItemCatalog.activate(registry, ROLE);
            try {
                scope.afterInvalidate = cleanupClose::close;
                failure(() -> cleanupClose.encode(node, () -> false), "closed", false);
                require(scope.invalidated.size() == 2, "cleanup close attempts both and refuses success");
            } finally { scope.afterInvalidate = () -> { }; cleanupClose.close(); }
        }
        checks.add("post_copy_cancel_close_cleanup_cancel_close_and_all_owned_invalidation_attempts");
        checks.add("cleanup_failure_typed_suppressed_secondary_and_later_call_recovers");
    }

    private static NativeItemException failure(Runnable operation, String suffix, boolean targetType) {
        try { operation.run(); }
        catch (NativeItemException failure) {
            Problem problem = failure.problem();
            require(problem.severity() == Problem.Severity.ERROR
                    && problem.code().equals(id("editor:native_items/" + suffix)), "typed native error " + suffix);
            if (targetType) require(problem.target().equals(TYPE.toString())
                    && problem.message() instanceof TextContent.Message message
                    && message.key().equals("editor.native_items." + suffix)
                    && message.arguments().equals(List.of(new TextContent.LiteralArgument(TYPE.toString()))),
                    "typed target/key/literal argument " + suffix);
            return failure;
        }
        throw new AssertionError("expected typed native failure " + suffix);
    }

    private static ExtensionRegistry isolated(Function<ProbeValue, ItemStack> factory) {
        ExtensionRegistryBuilder builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(NativeItemFactories.KIND);
        publish(builder, factory);
        ExtensionRegistry registry = builder.freeze();
        require(registry.metadata().problems().isEmpty(), "healthy controlled registry");
        return registry;
    }
    private static ObjectNode node(ObjectCatalog catalog, int count) {
        return catalog.capture(UUID.randomUUID(), Optional.empty(), POSITION, TYPE, ProbeValue.class, new ProbeValue(count));
    }
    private static EditorId id(String value) { return EditorId.parse(value); }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    private record ProbeValue(int count) {
        private ProbeValue { if (count < 1 || count > 127) throw new IllegalArgumentException("count"); }
    }
    private static final class ProbeType implements ObjectType<ProbeValue> {
        @Override public Class<ProbeValue> valueType() { return ProbeValue.class; }
        @Override public EditorId role() { return ROLE; }
        @Override public EditorId codecId() { return CODEC; }
        @Override public int schemaVersion() { return 1; }
        @Override public Set<Integer> readableSchemas() { return Set.of(1); }
        @Override public ProbeValue decode(int schema, byte[] encoding) {
            if (schema != 1 || encoding.length != Integer.BYTES) throw new IllegalArgumentException("schema/length");
            return new ProbeValue(ByteBuffer.wrap(encoding).getInt());
        }
        @Override public ProbeValue snapshot(ProbeValue value) { return new ProbeValue(value.count()); }
        @Override public List<Problem> validate(ProbeValue value) { return List.of(); }
        @Override public byte[] encode(ProbeValue value) { return ByteBuffer.allocate(Integer.BYTES).putInt(value.count()).array(); }
        @Override public DocumentDependencies dependencies(ProbeValue value) {
            return new DocumentDependencies(Set.of(), Set.of(), Set.of());
        }
    }

    private static final class ProbeCap implements ICapabilitySerializable<CompoundTag> {
        private int state;
        private boolean invalidated;
        private final LazyOptional<ProbeCap> optional = LazyOptional.of(() -> this);
        @Override public <T> LazyOptional<T> getCapability(Capability<T> capability, Direction side) {
            return capability == CAPABILITY ? optional.cast() : LazyOptional.empty();
        }
        @Override public CompoundTag serializeNBT() {
            require(!invalidated, "serializeNBT called after invalidation");
            CompoundTag tag = new CompoundTag(); tag.putInt("value", state); return tag;
        }
        @Override public void deserializeNBT(CompoundTag tag) { state = tag.getInt("value"); }
    }

    /** Listener exists only inside this scope; no probe stack/provider survives close. */
    public static final class CapabilityScope implements AutoCloseable {
        private boolean enabled;
        private ItemStack borrowed;
        private final Map<ItemStack, ProbeCap> providers = new IdentityHashMap<>();
        private final List<ItemStack> invalidated = new ArrayList<>();
        private final RuntimeException cleanupFailure = new IllegalStateException("Q53 controlled invalidation failure");
        private final AssertionError cleanupError = new AssertionError("Q53 controlled invalidation Error");
        private boolean errorFirst;
        private boolean failFirst;
        private Runnable afterInvalidate = () -> { };
        private CapabilityScope() { enabled = true; MinecraftForge.EVENT_BUS.register(this); }
        @SubscribeEvent
        public void attach(AttachCapabilitiesEvent<ItemStack> event) {
            if (!enabled || event.getObject().getItem() != Items.EMERALD) return;
            ItemStack stack = event.getObject();
            ProbeCap provider = new ProbeCap();
            providers.put(stack, provider);
            event.addCapability(ResourceLocation.fromNamespaceAndPath("native_json_probe", "state"), provider);
            event.addListener(() -> {
                require(stack != ItemStack.EMPTY && stack != borrowed, "borrowed/global stack invalidated by encode");
                invalidated.add(stack);
                provider.invalidated = true;
                provider.optional.invalidate();
                afterInvalidate.run();
                if (errorFirst) { errorFirst = false; throw cleanupError; }
                if (failFirst) { failFirst = false; throw cleanupFailure; }
            });
        }
        private ProbeCap cap(ItemStack stack) {
            ProbeCap result = stack.getCapability(CAPABILITY).orElseThrow(() -> new AssertionError("probe capability missing/invalid"));
            require(providers.get(stack) == result, "actual Forge attached provider identity");
            return result;
        }
        private void resetObservations() { invalidated.clear(); failFirst = false; errorFirst = false; }
        @Override public void close() {
            try { MinecraftForge.EVENT_BUS.unregister(this); }
            finally { enabled = false; providers.clear(); invalidated.clear(); borrowed = null; afterInvalidate = () -> { }; }
        }
    }
}
