package net.ptcrys.blockoffensive.client.key;

import net.ptcrys.blockoffensive.BlockOffensive;
import net.ptcrys.blockoffensive.client.data.CSClientData;
import net.ptcrys.blockoffensive.entity.CompositionC4Entity;
import net.ptcrys.blockoffensive.net.bomb.BombActionC2SPacket;
import net.ptcrys.fpsmatch.common.client.FPSMClient;
import net.ptcrys.fpsmatch.compat.gun.GunCompatManager;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.glfw.GLFW;

@OnlyIn(Dist.CLIENT)
public class DismantleBombKey {

    public static final KeyMapping DISMANTLE_BOMB_KEY = new KeyMapping("key.blockoffensive.dismantle_bomb.desc",
            KeyConflictContext.IN_GAME,
            KeyModifier.NONE,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_E,
            "key.category.blockoffensive");
    private static final DismantleInputEdge INPUT_EDGE = new DismantleInputEdge();

    @SubscribeEvent
    public static void onInspectPress(InputEvent.Key event) {
        INPUT_EDGE.accept(
                DISMANTLE_BOMB_KEY.matches(event.getKey(), event.getScanCode()),
                event.getAction(),
                GunCompatManager.isInGame()).ifPresent(action -> {
                    // RELEASE must reach INPUT_EDGE even after a screen, death or match change.
                    if (action) {
                        prioritizeC4Interaction();
                    }
                    BlockOffensive.INSTANCE.sendToServer(new BombActionC2SPacket(action));
                });
    }

    private static void prioritizeC4Interaction() {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null) return;

        var data = FPSMClient.getGlobalData();
        boolean activeCsMatch = data.isInMap() && data.isCurrentGameType("cs") && CSClientData.isStart;
        boolean aliveParticipant = player.isAlive() && !data.isSpectator() && data.isLiving(player.getUUID()) && data.getCurrentClientTeam().filter(team -> team.isNormal() && team.gameType.equals(data.getCurrentGameType()) && team.mapName.equals(data.getCurrentMap()) && team.hasPlayer(player.getUUID())).isPresent();
        boolean sameKey = DISMANTLE_BOMB_KEY.getKey().equals(mc.options.keyInventory.getKey());
        boolean gameplayVisible = mc.screen == null && mc.getOverlay() == null;
        if (!DismantleInteractionPriority.canInspect(sameKey, activeCsMatch, aliveParticipant, gameplayVisible)) return;

        // Match BombActionC2SPacket's eye/view ray and two-block reach, including block occlusion.
        var hit = ProjectileUtil.getHitResultOnViewVector(player, entity -> entity instanceof CompositionC4Entity, 2);
        boolean liveC4Hit = hit instanceof EntityHitResult entityHit && entityHit.getEntity() instanceof CompositionC4Entity c4 && c4.isAlive() && c4.getDeleteTime() == 0;
        if (DismantleInteractionPriority.shouldConsumeInventory(sameKey, activeCsMatch, aliveParticipant, gameplayVisible, liveC4Hit)) {
            // KeyboardHandler has already queued this PRESS for both mappings. Consume only
            // inventory's click; its held state and the dismantle mapping remain untouched.
            mc.options.keyInventory.consumeClick();
        }
    }
}
