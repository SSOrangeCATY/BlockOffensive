package net.ptcrys.fpsmatch.editor.core.nativejsonprobe;

import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.blockoffensive.editor.host.v1201.runtime.BoDmSavedRuntimeAdapter;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.item.NativeItemCatalog;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.PreparedRuntime;
import net.ptcrys.fpsmatch.FPSMatch;

/** One synchronous attempt on END CLIENT_TICK, with no world, connection or reload active. */
@Mod.EventBusSubscriber(modid = "blockoffensive", value = Dist.CLIENT)
public final class ClientNativeJsonProbe {
    private static boolean attempted;

    private ClientNativeJsonProbe() { }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("q53.probe.enabled")) throw new IllegalStateException("Explicit q53.probe.enabled=true required");
        if (event.phase != TickEvent.Phase.END || attempted) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread() || minecraft.level != null || minecraft.getConnection() != null
                || minecraft.getOverlay() != null || !(minecraft.screen instanceof TitleScreen)) return;
        attempted = true;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scope", "REAL_CLIENT_REGISTERED_NATIVE_ITEM_JSON_ENCODING");
        result.put("owner", true);
        result.put("ownerThread", Thread.currentThread().getName());
        result.put("worldEntered", false);
        result.put("resourceProducers", 0);
        long started = System.nanoTime();
        boolean passed = false;
        try {
            result.put("processId", ProcessHandle.current().pid());
            result.put("processStartedAt", ProcessHandle.current().info().startInstant().orElseThrow().toString());
            if (!Boolean.getBoolean("q53.probe.enabled")) throw new IllegalStateException("Q53 disabled");
            Map<String, String> versions = new LinkedHashMap<>();
            versions.put("minecraft", SharedConstants.getCurrentVersion().getName());
            ModList.get().getMods().stream().sorted(java.util.Comparator.comparing(info -> info.getModId()))
                    .forEach(info -> versions.put(info.getModId(), info.getVersion().toString()));
            result.put("versions", versions);
            result.put("loadedNativeImplementation", loadedImplementation());
            result.put("loadedPreparedImplementation", loadedPreparedImplementation());
            FPSMatch fpsmatch = (FPSMatch) ModList.get().getModContainerById(FPSMatch.MODID).orElseThrow().getMod();
            ExtensionRegistry registry = fpsmatch.editorRegistry();
            if (!registry.metadata().problems().isEmpty()) throw new IllegalStateException("Registry diagnostics present");
            result.put("contract", NativeItemJsonChecks.run(registry));
            Map<String, Object> dm = NativeJsonDmCheck.run(registry, minecraft.gameDirectory.toPath());
            result.put("dm", dm);
            if (!"PASS".equals(dm.get("phase"))) throw new IllegalStateException("Saved DM acceptance: " + dm.get("phase"));
            result.put("failures", List.of());
            passed = true;
        } catch (Exception | Error failure) {
            result.put("failures", List.of(failure.getClass().getName() + ": " + failure.getMessage()));
            failure.printStackTrace(System.err);
        }
        boolean contextAfter = minecraft.isSameThread() && minecraft.level == null && minecraft.getConnection() == null
                && minecraft.getOverlay() == null && minecraft.screen instanceof TitleScreen;
        result.put("titleContextAfter", contextAfter);
        if (!contextAfter) {
            passed = false;
            result.put("contextFailure", "title owner/no-world/no-connection/no-overlay context changed");
        }
        result.put("phase", passed ? "PASS" : "FAILED");
        result.put("elapsedNanos", System.nanoTime() - started);
        result.put("levelNull", minecraft.level == null);
        result.put("connectionNull", minecraft.getConnection() == null);
        try {
            Path game = ProbePaths.game(minecraft.gameDirectory.toPath().toAbsolutePath().normalize());
            ProbePaths.existingDirectories(game.getParent());
            Files.writeString(game.getParent().resolve("q53-result.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(result) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException writeFailure) {
            passed = false;
            System.out.println("Q53_NATIVE_ITEM_RESULT_WRITE_ERROR kind=" + writeFailure.getClass().getSimpleName());
            writeFailure.printStackTrace(System.err);
        }
        System.out.println(passed ? "Q53_NATIVE_ITEM_PASS" : "Q53_NATIVE_ITEM_FAILED");
    }

    /** The target class loader's exact resources, not a guessed build path or bootstrap lookup. */
    private static Map<String, Object> loadedImplementation() throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String suffix : List.of("", "$EncodingScope", "$NativeState")) {
            String name = NativeItemCatalog.class.getName() + suffix;
            Class<?> target = suffix.isEmpty() ? NativeItemCatalog.class
                    : Class.forName(name, false, NativeItemCatalog.class.getClassLoader());
            String resource = "/" + name.replace('.', '/') + ".class";
            byte[] bytes;
            try (InputStream input = target.getResourceAsStream(resource)) {
                if (input == null) throw new IOException("loaded implementation resource missing: " + resource);
                bytes = input.readAllBytes();
            }
            var codeSource = target.getProtectionDomain().getCodeSource();
            if (codeSource == null) throw new IOException("loaded implementation code source missing: " + name);
            result.put(name, Map.of("resource", resource, "bytes", bytes.length,
                    "sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
                    "codeSource", codeSource.getLocation().toExternalForm(),
                    "classLoader", target.getClassLoader().getClass().getName()));
        }
        return result;
    }

    /** Same loaded-resource capture for the production preparation path and its native bridge. */
    private static Map<String, Object> loadedPreparedImplementation() throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        Class<?> cancellation = Class.forName(BoDmSavedRuntimeAdapter.class.getName() + "$Cancellation",
                false, BoDmSavedRuntimeAdapter.class.getClassLoader());
        for (Class<?> target : List.of(LocalProjectAccess.class, PreparedRuntime.class,
                BoDmSavedRuntimeAdapter.class, cancellation)) {
            String name = target.getName();
            String resource = "/" + name.replace('.', '/') + ".class";
            byte[] bytes;
            try (InputStream input = target.getResourceAsStream(resource)) {
                if (input == null) throw new IOException("loaded preparation resource missing: " + resource);
                bytes = input.readAllBytes();
            }
            var codeSource = target.getProtectionDomain().getCodeSource();
            if (codeSource == null) throw new IOException("loaded preparation code source missing: " + name);
            result.put(name, Map.of("resource", resource, "bytes", bytes.length,
                    "sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
                    "codeSource", codeSource.getLocation().toExternalForm(),
                    "classLoader", target.getClassLoader().getClass().getName()));
        }
        return result;
    }

}
