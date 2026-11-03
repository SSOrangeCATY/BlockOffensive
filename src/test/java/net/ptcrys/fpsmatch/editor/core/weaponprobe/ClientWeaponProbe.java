package net.ptcrys.fpsmatch.editor.core.weaponprobe;

import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Runs synchronously once on the client owner thread, at a title screen without a world. */
@Mod.EventBusSubscriber(modid = "blockoffensive", value = Dist.CLIENT)
public final class ClientWeaponProbe {
    private static boolean attempted;

    private ClientWeaponProbe() { }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("q41.probe.enabled")) throw new IllegalStateException("Explicit q41.probe.enabled=true required");
        if (event.phase != TickEvent.Phase.END || attempted) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread() || minecraft.level != null
                || !(minecraft.screen instanceof TitleScreen)) return;
        attempted = true;
        try {
            if (!Boolean.getBoolean("q41.probe.enabled")) {
                throw new IllegalStateException("Q41 probe disabled");
            }
            System.out.println("Q41_NATIVE_PROBE_START ownerThread=true titleScreen=true levelNull=true");
            NativeItemDiagnostic.run();
        } catch (IOException failure) {
            System.out.println("Q41_NATIVE_PROBE_FAILED kind=fixture_io");
            throw new IllegalStateException("Q41 fixture read failed", failure);
        } catch (RuntimeException | Error failure) {
            System.out.println("Q41_NATIVE_PROBE_FAILED kind=" + failure.getClass().getSimpleName());
            throw failure;
        }
    }
}
