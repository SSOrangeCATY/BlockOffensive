package net.ptcrys.fpsmatch.editor.core.registrationprobe;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.host.forge.EditorRegistrationEvent;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.core.types.DocumentTypes;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.FPSMatch;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.loading.FMLEnvironment;
import thirdparty.q37.PublicRegistrationContribution;

/** Development-only external MOD consumer; normal builds never contain this source set. */
@Mod.EventBusSubscriber(modid = "blockoffensive", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class RegistrationProbe {
    public static final String MOD_ID = "editor_registration_probe";
    private static boolean verified;

    private RegistrationProbe() { }

    private static void requireEnabled() {
        if (!Boolean.getBoolean("q37.probe.enabled")) {
            throw new IllegalStateException("Q37 probe must only load in its isolated acceptance run");
        }
    }

    @SubscribeEvent
    public static void commonSetup(FMLCommonSetupEvent event) {
        requireEnabled();
        MinecraftForge.EVENT_BUS.addListener((ServerAboutToStartEvent starting) -> verify("SERVER_ABOUT_TO_START"));
    }

    @SubscribeEvent
    public static void register(EditorRegistrationEvent event) {
        requireEnabled();
        String version = ModList.get().getModContainerById("blockoffensive").orElseThrow()
                .getModInfo().getVersion().toString();
        PublicRegistrationContribution.register(event, version);
        if (Boolean.getBoolean("q37.probe.failRegistration")) {
            throw new IllegalStateException("Q37_INTENTIONAL_REGISTRATION_FAILURE");
        }
    }

    static synchronized void verify(String phase) {
        if (verified) return;
        FPSMatch fpsmatch = (FPSMatch) ModList.get().getModContainerById(FPSMatch.MODID).orElseThrow().getMod();
        ExtensionRegistry registry = fpsmatch.editorRegistry();
        Contribution.Side expected = FMLEnvironment.dist.isClient()
                ? Contribution.Side.CLIENT : Contribution.Side.COMMON;
        PublicRegistrationContribution.verify(registry, expected);
        require(registry.metadata().problems().isEmpty(), "registry diagnostics");
        require(registry.find(DocumentTypes.KIND, BoMapValues.CS_DOCUMENT).isPresent(), "BO CS document");
        require(registry.find(DocumentTypes.KIND, BoMapValues.DM_DOCUMENT).isPresent(), "BO DM document");
        require(registry.find(ValueTypes.KIND, SpatialValues.POINT).isPresent(), "FPS point");
        require(registry.find(ValueTypes.KIND, MapDomainValues.TEAM).isPresent(), "FPS team");
        String fpsVersion = ModList.get().getModContainerById("fpsmatch").orElseThrow().getModInfo().getVersion().toString();
        String boVersion = ModList.get().getModContainerById("blockoffensive").orElseThrow().getModInfo().getVersion().toString();
        require(registry.metadata().modules().get(SpatialValues.MODULE).buildVersion().equals(fpsVersion), "FPS spatial build");
        require(registry.metadata().modules().get(MapDomainValues.MODULE).buildVersion().equals(fpsVersion), "FPS map build");
        require(registry.metadata().modules().get(BoMapValues.MODULE).buildVersion().equals(boVersion), "BO build");
        verified = true;
        System.out.println("Q37_HOST_READY phase=" + phase + " side=" + expected
                + " modules=" + registry.metadata().modules().size()
                + " contributions=" + registry.metadata().contributions().size()
                + " fpsVersion=" + fpsVersion + " boVersion=" + boVersion);
    }

    private static void require(boolean condition, String label) {
        if (!condition) throw new IllegalStateException("Q37 verification failed: " + label);
    }

}
