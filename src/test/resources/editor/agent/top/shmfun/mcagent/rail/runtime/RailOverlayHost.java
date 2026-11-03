package top.shmfun.mcagent.rail.runtime;

final class RailOverlayHost {
    private RailOverlayHost() {
    }

    static void refresh(String railId, String minecraftVersion, String targetRuntime) {
        Object minecraft = MinecraftRuntimeLocator.minecraftInstance();
        if (minecraft == null) {
            return;
        }
        try {
            MinecraftProcessInputBridge.onMinecraftThread(minecraft, () -> {
                refreshOnOwner(railId, minecraftVersion, targetRuntime);
                return null;
            });
        } catch (Exception exception) {
            throw new IllegalStateException("owner-thread overlay refresh failed", exception);
        }
    }

    private static void refreshOnOwner(String railId, String minecraftVersion, String targetRuntime) {
        MinimalRailVisualOverlay.setRuntimeContext(railId, minecraftVersion, targetRuntime);
        if (MinecraftProcessScreenOverlayBridge.refresh()) {
            MinecraftProcessUiIndicatorBridge.skip("screen_overlay_preferred");
            MinecraftProcessHudTitleBridge.skip("screen_overlay_preferred");
            MinecraftProcessVisualBridge.refreshWindowMarker(railId, minecraftVersion, targetRuntime);
            return;
        }
        if (MinecraftProcessUiIndicatorBridge.refresh(railId, minecraftVersion, targetRuntime)) {
            MinecraftProcessHudTitleBridge.skip("runtime_ui_indicator_preferred");
            MinecraftProcessVisualBridge.refreshWindowMarker(railId, minecraftVersion, targetRuntime);
            return;
        }
        MinecraftProcessHudTitleBridge.refresh(railId, minecraftVersion, targetRuntime);
        MinecraftProcessVisualBridge.refreshWindowMarker(railId, minecraftVersion, targetRuntime);
    }
}
