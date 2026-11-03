package net.ptcrys.blockoffensive.client.screen.hud;

import net.ptcrys.blockoffensive.client.data.CSClientData;
import net.ptcrys.fpsmatch.core.data.PlayerData;
import net.ptcrys.fpsmatch.util.RenderUtil;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import com.mojang.blaze3d.systems.RenderSystem;

import java.util.*;
import java.util.Comparator;

import static net.ptcrys.fpsmatch.util.RenderUtil.color;

public class CSDMOverlay {

    public static int textRoundTimeColor = color(255, 255, 255);
    public static int textFontColor = color(138, 118, 110);

    private final Minecraft minecraft = Minecraft.getInstance();

    /** Text and font measurements shared by layout and rendering for one frame. */
    public record FrameText(
                            Component timeText,
                            int timeColor,
                            Optional<Component> statusText,
                            int statusColor,
                            CSHudSafeAreaLayouts.CsdmTextMetrics metrics) {

        public FrameText {
            Objects.requireNonNull(timeText, "timeText");
            Objects.requireNonNull(statusText, "statusText");
            Objects.requireNonNull(metrics, "metrics");
        }
    }

    public FrameText captureFrameText() {
        Font font = minecraft.font;
        Component time = getRoundTimeString();
        int timeColor = textRoundTimeColor;
        Component protection = respawnProtectionText();
        Component status = protection != null ? protection : standingText();
        return new FrameText(time, timeColor, Optional.ofNullable(status),
                protection != null ? 0xFF8EE6A1 : 0xFFE7EDF2,
                new CSHudSafeAreaLayouts.CsdmTextMetrics(font.lineHeight, font.width(time),
                        status != null ? font.width(status) : 0, status != null));
    }

    public void render(GuiGraphics guiGraphics, int screenWidth, int screenHeight) {
        int players = RenderUtil.getTeamsPlayerInfo().values().stream().mapToInt(List::size).sum();
        FrameText text = captureFrameText();
        render(guiGraphics, CSHudSafeAreaLayouts.csdmScoreboard(screenWidth, screenHeight, players, text.metrics()), text);
    }

    public void render(
                       GuiGraphics guiGraphics,
                       CSHudSafeAreaLayouts.CsdmScoreboardLayout layout,
                       FrameText text) {
        Font font = minecraft.font;
        if (minecraft.player == null) return;

        renderTimeCounter(guiGraphics, font, layout, text);

        renderPlayerAvatars(guiGraphics, font, layout);
    }

    private void renderTimeCounter(
                                   GuiGraphics guiGraphics,
                                   Font font,
                                   CSHudSafeAreaLayouts.CsdmScoreboardLayout layout,
                                   FrameText text) {
        int centerX = layout.centerX();
        int startY = layout.startY();
        int timeBarHeight = layout.timeBarHeight();
        int timeAreaWidth = layout.timeAreaWidth();
        guiGraphics.fillGradient(centerX - timeAreaWidth, startY, centerX + timeAreaWidth, startY + timeBarHeight, -1072689136, -804253680);

        renderTextLine(guiGraphics, font, layout.timeText(), centerX, text.timeText(),
                text.metrics().timeWidth(), text.timeColor());
        if (text.statusText().isPresent() && layout.statusText().isPresent()) {
            renderTextLine(guiGraphics, font, layout.statusText().get(), centerX, text.statusText().get(),
                    text.metrics().statusWidth(), text.statusColor());
        }
    }

    private void renderTextLine(
                                GuiGraphics guiGraphics,
                                Font font,
                                CSHudSafeAreaLayouts.CsdmTextLineLayout line,
                                int centerX,
                                Component text,
                                int measuredWidth,
                                int textColor) {
        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(centerX - measuredWidth * line.scale() / 2.0f, line.bounds().y(), 0);
        guiGraphics.pose().scale(line.scale(), line.scale(), 1.0f);
        guiGraphics.drawString(font, text, 0, 0, textColor, false);
        guiGraphics.pose().popPose();
    }

    private Component standingText() {
        LocalPlayer local = minecraft.player;
        if (local == null) return null;
        List<PlayerInfo> ranked = rankedPlayers();
        int selfIndex = -1;
        int leaderScore = 0;
        int ownScore = 0;
        for (int i = 0; i < ranked.size(); i++) {
            PlayerInfo player = ranked.get(i);
            int score = getPlayerScore(player);
            if (i == 0) leaderScore = score;
            if (player.getProfile().getId().equals(local.getUUID())) {
                selfIndex = i;
                ownScore = score;
            }
        }
        if (selfIndex < 0) return null;
        int deficit = Math.max(0, leaderScore - ownScore);
        return Component.translatable("blockoffensive.hud.csdm.standing",
                selfIndex + 1, ownScore, deficit);
    }

    private Component respawnProtectionText() {
        if (!CSClientData.canOpenShop || CSClientData.shopCloseTime <= 0) return null;
        return Component.translatable("blockoffensive.hud.csdm.spawn_protection", CSClientData.shopCloseTime);
    }

    private void renderPlayerAvatars(
                                     GuiGraphics guiGraphics,
                                     Font font,
                                     CSHudSafeAreaLayouts.CsdmScoreboardLayout layout) {
        float scaleFactor = layout.scale();
        int avatarSize = layout.avatars().avatarSize();
        int scoreBgHeight = layout.scoreBgHeight();
        // 获取所有玩家信息
        List<PlayerInfo> allPlayers = rankedPlayers();

        // 最多显示15个玩家
        int maxPlayers = Math.min(layout.avatars().count(), allPlayers.size());
        List<PlayerInfo> topPlayers = allPlayers.subList(0, maxPlayers);

        // 渲染玩家头像和分数
        for (int i = 0; i < topPlayers.size(); i++) {
            PlayerInfo player = topPlayers.get(i);
            Optional<PlayerData> playerData = RenderUtil.getPlayerData(player);
            if (playerData.isEmpty()) continue;
            PlayerData data = playerData.get();
            int drawX = layout.avatars().xAt(i);
            int startY = layout.avatars().y();

            // 渲染玩家头像
            renderPlayerAvatar(guiGraphics, player, data, drawX, startY, avatarSize);

            // 渲染分数背景
            guiGraphics.fillGradient(drawX, startY + avatarSize, drawX + avatarSize, startY + avatarSize + scoreBgHeight, -1072689136, -804253680);

            // 渲染分数
            int playerScore = data.getScores();
            Component scoreText = Component.literal(String.valueOf(playerScore)).withStyle(ChatFormatting.BOLD);
            float scoreScale = scaleFactor * 0.8f;

            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(drawX + (float) avatarSize / 2, startY + avatarSize + (float) scoreBgHeight / 2, 0);
            guiGraphics.pose().scale(scoreScale, scoreScale, 1.0f);
            guiGraphics.drawString(font, scoreText,
                    -font.width(scoreText) / 2,
                    -font.lineHeight / 2,
                    textFontColor,
                    false);
            guiGraphics.pose().popPose();
        }
    }

    private void renderPlayerAvatar(GuiGraphics guiGraphics, PlayerInfo player, PlayerData data, int x, int y, int size) {
        // 灰度头像(dead)
        float r = 1f, g = 1f, b = 1f, a = 1f;
        if (!data.isLiving()) {
            r = g = b = 0.3f;
        }
        RenderSystem.setShaderColor(r, g, b, a);

        int margin = 1;
        int avX = x + margin;
        int avY = y + margin;
        int smallAvSize = size - margin * 2;

        PlayerFaceRenderer.draw(guiGraphics, player.getSkinLocation(), avX, avY, smallAvSize);

        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    private int getPlayerScore(PlayerInfo player) {
        return RenderUtil.getPlayerData(player).map(PlayerData::getScores).orElse(0);
    }

    private List<PlayerInfo> rankedPlayers() {
        List<PlayerInfo> allPlayers = new ArrayList<>();
        RenderUtil.getTeamsPlayerInfo().values().forEach(allPlayers::addAll);
        allPlayers.sort(Comparator.comparingInt(this::getPlayerScore).reversed()
                .thenComparing(player -> player.getProfile().getName(), String.CASE_INSENSITIVE_ORDER));
        return allPlayers;
    }

    private Component getRoundTimeString() {
        if (CSClientData.time == -1 && !CSClientData.isWaitingWinner) {
            return Component.translatable("blockoffensive.hud.time_placeholder").withStyle(net.minecraft.ChatFormatting.BOLD);
        }
        return getCSGameTime();
    }

    public static Component getCSGameTime() {
        return Component.literal(formatTime(CSClientData.time / 20)).withStyle(net.minecraft.ChatFormatting.BOLD);
    }

    public static String formatTime(int totalSeconds) {
        int remainingMinutes = totalSeconds / 60;
        int remainingSecondsPart = totalSeconds % 60;

        if (remainingMinutes == 0 && remainingSecondsPart <= 10) {
            textRoundTimeColor = color(240, 40, 40);
        } else {
            textRoundTimeColor = color(255, 255, 255);
        }

        String minutesPart = String.format("%02d", remainingMinutes);
        String secondsPart = String.format("%02d", remainingSecondsPart);

        return minutesPart + ":" + secondsPart;
    }
}
