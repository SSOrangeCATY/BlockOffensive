package thirdparty.q37;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionKind;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.common.host.forge.EditorRegistrationEvent;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;

/** Compiled independently using captured public libraries and provided Forge event APIs only. */
public final class PublicRegistrationContribution {
    private static final EditorId MODULE = EditorId.parse("q37:external_java_module");
    private static final EditorId MARKER = EditorId.parse("q37:startup_marker");
    private static final ExtensionKind<String> KIND =
            new ExtensionKind<>(EditorId.parse("q37:startup_markers"), String.class);
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static volatile EditorRegistrationEvent observedEvent;
    private static volatile ExtensionRegistryBuilder observedBuilder;
    private static volatile Contribution.Side observedEnvironment;
    private static volatile String observedVersion;

    private PublicRegistrationContribution() { }

    public static void register(EditorRegistrationEvent event, String version) {
        if (CALLS.incrementAndGet() != 1) throw new IllegalStateException("registration was repeated");
        ExtensionRegistryBuilder builder = event.registry();
        observedEvent = event;
        observedBuilder = builder;
        observedEnvironment = event.environment();
        observedVersion = version;
        builder.define(KIND);
        builder.addModule(new ModuleSpec(MODULE, version, new ApiVersion(1, 0), Set.of(), Set.of()));
        builder.add(KIND, new Contribution(new ContributionKey(KIND.id(), MARKER), MODULE,
                Contribution.Side.COMMON, Set.of()), "external-java-contribution");
        System.out.println("Q37_EXTERNAL_REGISTERED side=" + observedEnvironment + " version=" + version);
    }

    public static void verify(ExtensionRegistry registry, Contribution.Side expected) {
        require(CALLS.get() == 1, "one callback");
        require(observedEnvironment == expected, "physical side");
        require(registry.find(KIND, MARKER).orElseThrow().equals("external-java-contribution"), "implementation");
        require(registry.metadata().modules().get(MODULE).buildVersion().equals(observedVersion), "build version");
        requireClosed(() -> observedEvent.registry());
        requireClosed(() -> observedEvent.environment());
        requireClosed(() -> observedBuilder.freeze());
        System.out.println("Q37_PUBLIC_HOST_CONSUMER_PASS source="
                + PublicRegistrationContribution.class.getProtectionDomain().getCodeSource().getLocation());
    }

    private static void require(boolean condition, String label) {
        if (!condition) throw new IllegalStateException("External consumer verification failed: " + label);
    }

    private static void requireClosed(Runnable action) {
        try {
            action.run();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new IllegalStateException("Late registration authority remained active");
    }
}
