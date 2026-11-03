package net.ptcrys.blockoffensive.client.screen.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CSHudSafeAreaLayoutsTest {

    @Test
    void measuredStatusAndTimerRowsStaySeparateAtSmallGuiSizes() {
        // Representative measured widths for standing and protection; font rendering is verified in-game.
        for (int[] viewport : new int[][] {{640, 360}, {320, 180}}) {
            for (int lineHeight : new int[] {9, 12, 16}) {
                for (int statusWidth : new int[] {180, 320}) {
                    for (int players : new int[] {0, 1, 15}) {
                        var metrics = new CSHudSafeAreaLayouts.CsdmTextMetrics(lineHeight, 33, statusWidth, true);
                        var layout = CSHudSafeAreaLayouts.csdmScoreboard(viewport[0], viewport[1], players, metrics);
                        var status = layout.statusText().orElseThrow();
                        assertTrue(status.bounds().y() > layout.startY() + layout.timeBarHeight());
                        assertTrue(layout.avatars().y() > status.bounds().bottom());
                        assertFalse(layout.timeText().bounds().intersects(status.bounds()));
                        assertLineContained(layout.bounds(), layout.timeText(), layout.centerX(), 33, lineHeight);
                        assertLineContained(layout.bounds(), status, layout.centerX(), statusWidth, lineHeight);
                        layout.avatars().bounds().ifPresent(avatars -> assertContained(layout.bounds(), avatars));
                    }
                }
            }
        }
    }

    @Test
    void longLocalizedStatusFitsViewportAndExpandsThePublishedSafeArea() {
        var metrics = new CSHudSafeAreaLayouts.CsdmTextMetrics(9, 33, 800, true);
        for (boolean spectator : new boolean[] {false, true}) {
            var geometry = CSHudSafeAreaLayouts.geometry(CSHudSafeAreaLayouts.GameType.CSDM,
                    320, 180, 1, 0, spectator, false, true, 64, 18, 12, 12, 24, false, false, metrics);
            var layout = (CSHudSafeAreaLayouts.CsdmScoreboardLayout) geometry.scoreboardLayout();
            var status = layout.statusText().orElseThrow();
            assertTrue(status.scale() < 0.65f);
            assertTrue(status.bounds().x() >= 0);
            assertTrue(status.bounds().right() <= 320);
            assertTrue(status.bounds().x() < layout.avatars().bounds().orElseThrow().x());
            assertEquals(layout.bounds(), geometry.safeAreas().get(CSHudSafeAreaLayouts.ID_SCOREBOARD));
            assertLineContained(geometry.scoreboard(), status, layout.centerX(), 800, 9);
            assertTrue(geometry.topStatus().vote().orElseThrow().y() > geometry.scoreboard().bottom());
        }
    }

    @Test
    void wideTimerUsesItsMeasuredWidthAndFontHeight() {
        var metrics = new CSHudSafeAreaLayouts.CsdmTextMetrics(16, 200, 0, false);
        var layout = CSHudSafeAreaLayouts.csdmScoreboard(640, 360, 0, metrics);
        var timerBackground = new ScreenRect(layout.centerX() - layout.timeAreaWidth(), layout.startY(),
                layout.timeAreaWidth() * 2, layout.timeBarHeight());
        assertLineContained(timerBackground, layout.timeText(), layout.centerX(), 200, 16);
        assertContained(layout.bounds(), timerBackground);
    }

    @Test
    void absentStatusDoesNotReserveAnInvisibleTextRow() {
        var absent = CSHudSafeAreaLayouts.csdmScoreboard(640, 360, 1,
                new CSHudSafeAreaLayouts.CsdmTextMetrics(9, 33, 0, false));
        var visible = CSHudSafeAreaLayouts.csdmScoreboard(640, 360, 1,
                new CSHudSafeAreaLayouts.CsdmTextMetrics(9, 33, 180, true));
        assertTrue(absent.statusText().isEmpty());
        assertTrue(absent.avatars().y() > absent.startY() + absent.timeBarHeight());
        assertTrue(absent.avatars().y() < visible.avatars().y());
    }

    @Test
    void csGeometryDoesNotDependOnDeathmatchMeasurements() {
        var withoutMetrics = CSHudSafeAreaLayouts.geometry(CSHudSafeAreaLayouts.GameType.CS,
                640, 360, 5, 5, false, false, true, 64, 18, 12, 12, 24, true, false, null);
        var withMetrics = CSHudSafeAreaLayouts.geometry(CSHudSafeAreaLayouts.GameType.CS,
                640, 360, 5, 5, false, false, true, 64, 18, 12, 12, 24, true, false,
                new CSHudSafeAreaLayouts.CsdmTextMetrics(16, 200, 800, true));
        assertEquals(withoutMetrics, withMetrics);
    }

    private static void assertLineContained(ScreenRect outer, CSHudSafeAreaLayouts.CsdmTextLineLayout line,
                                            int centerX, int measuredWidth, int lineHeight) {
        assertContained(outer, line.bounds());
        float left = centerX - measuredWidth * line.scale() / 2.0f;
        float right = centerX + measuredWidth * line.scale() / 2.0f;
        assertTrue(line.bounds().x() <= left);
        assertTrue(line.bounds().right() >= right);
        assertTrue(line.bounds().height() >= lineHeight * line.scale());
    }

    private static void assertContained(ScreenRect outer, ScreenRect inner) {
        assertTrue(outer.x() <= inner.x());
        assertTrue(outer.y() <= inner.y());
        assertTrue(outer.right() >= inner.right());
        assertTrue(outer.bottom() >= inner.bottom());
    }
}
