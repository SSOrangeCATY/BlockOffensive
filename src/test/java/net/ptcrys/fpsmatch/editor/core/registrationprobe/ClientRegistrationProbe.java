package net.ptcrys.fpsmatch.editor.core.registrationprobe;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The loader filters this subscriber before initialization on a dedicated server. */
@Mod.EventBusSubscriber(modid = "blockoffensive", value = Dist.CLIENT)
public final class ClientRegistrationProbe {
    private ClientRegistrationProbe() { }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("q37.probe.enabled")) throw new IllegalStateException("Explicit q37.probe.enabled=true required");
        if (event.phase == TickEvent.Phase.END) RegistrationProbe.verify("CLIENT_TICK");
    }
}
