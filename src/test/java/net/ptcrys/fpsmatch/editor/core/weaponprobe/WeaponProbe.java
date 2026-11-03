package net.ptcrys.fpsmatch.editor.core.weaponprobe;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;

/** Development-only diagnostic; excluded from ordinary game builds. */
@Mod.EventBusSubscriber(modid = "blockoffensive", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class WeaponProbe {
    private WeaponProbe() { }

    @SubscribeEvent
    public static void commonSetup(FMLCommonSetupEvent event) {
        if (!Boolean.getBoolean("q41.probe.enabled")) {
            throw new IllegalStateException("Q41 probe requires its isolated acceptance launch");
        }
    }
}
