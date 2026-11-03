package top.shmfun.mcagent.rail.runtime;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

final class MinimalRailWorldEntryBridge {
    private MinimalRailWorldEntryBridge() {
    }

    static boolean worldLoaded() {
        MinecraftReflectionProbe.Snapshot snapshot = MinecraftReflectionProbe.snapshot();
        return snapshot.worldPresent() || snapshot.playerPresent();
    }

    static String currentWorldId(String fallbackWorldId) {
        Object minecraft = MinecraftReflectionProbe.minecraftInstance();
        if (minecraft == null) {
            return "menu";
        }
        try {
            return MinecraftProcessInputBridge.onMinecraftThread(minecraft, () -> currentWorldIdDirect(minecraft, fallbackWorldId));
        } catch (Exception | LinkageError ignored) {
            return currentWorldIdDirect(minecraft, fallbackWorldId);
        }
    }

    static String joinWorld(String worldId) throws Exception {
        Object minecraft = MinecraftProcessInputBridge.requireMinecraft();
        return MinecraftProcessInputBridge.onMinecraftThread(minecraft, () -> {
            MinimalRailWorldJoinResolver.JoinResult result = MinimalRailWorldJoinResolver.joinWorld(minecraft, worldId);
            return "{\"ok\":true,\"action\":\"join\",\"state\":\"joining\","
                    + "\"world_id\":\"" + MinimalRailRuntime.json(worldId) + "\","
                    + "\"entry_mode\":\"" + MinimalRailRuntime.json(result.entryMode()) + "\","
                    + result.diagnosticJson() + ","
                    + "\"support_level\":\"minimal_reflection_runtime\"}";
        });
    }

    static String leaveWorld(boolean dryRun) throws Exception {
        if (dryRun) {
            return "{\"ok\":true,\"action\":\"leave\",\"state\":\"dry_run\",\"support_level\":\"minimal_reflection_runtime\"}";
        }
        return "{\"ok\":false,\"action\":\"leave\",\"state\":\"blocked\","
                + "\"reason\":\"world_leave_requires_pause_menu_save_and_quit\","
                + "\"support_level\":\"minimal_reflection_runtime\"}";
    }

    private static String currentWorldIdDirect(Object minecraft, String fallbackWorldId) {
        try {
            String serverName = singleplayerServerWorldName(minecraft);
            if (!serverName.isEmpty()) {
                return serverName;
            }
            String localName = stringField(minecraft, "loadedWorldId", "levelId", "worldId");
            if (!localName.isEmpty()) {
                return localName;
            }
            if (worldLoaded()) {
                return fallbackWorldId == null || fallbackWorldId.isEmpty() ? "loaded_world" : fallbackWorldId;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Fall through to the stable minimal status values below.
        }
        return "menu";
    }

    private static String singleplayerServerWorldName(Object minecraft) throws ReflectiveOperationException {
        Method hasSingleplayer = noArgMethod(minecraft.getClass(), "hasSingleplayerServer", "isIntegratedServerRunning", "func_71387_A", "m_91093_");
        if (hasSingleplayer != null && hasSingleplayer.getReturnType() == boolean.class) {
            hasSingleplayer.setAccessible(true);
            if (!Boolean.TRUE.equals(hasSingleplayer.invoke(minecraft))) {
                return "";
            }
        }
        Object server = invokeNoArg(minecraft, "getSingleplayerServer", "getIntegratedServer", "func_71401_C", "m_91094_");
        if (server == null) {
            return "";
        }
        Object data = invokeNoArg(server, "getWorldData", "getSaveProperties", "func_240793_aU_", "m_129910_");
        if (data == null) {
            return stringField(server, "levelName", "worldName", "name");
        }
        String name = invokeStringNoArg(data, "getLevelName", "getName", "func_76065_j", "m_5462_");
        if (!name.isEmpty()) {
            return name;
        }
        return stringField(data, "levelName", "worldName", "name");
    }

    private static Object invokeNoArg(Object owner, String... names) throws ReflectiveOperationException {
        for (String name : names) {
            Method method = noArgMethod(owner.getClass(), name);
            if (method == null) {
                continue;
            }
            method.setAccessible(true);
            try {
                Object value = method.invoke(owner);
                if (value != null) {
                    return value;
                }
            } catch (InvocationTargetException exception) {
                throw exception;
            }
        }
        return null;
    }

    private static String invokeStringNoArg(Object owner, String... names) throws ReflectiveOperationException {
        Object value = invokeNoArg(owner, names);
        return value instanceof String ? (String) value : "";
    }

    private static String stringField(Object owner, String... names) throws ReflectiveOperationException {
        for (String name : names) {
            Field field = field(owner.getClass(), name);
            if (field == null || field.getType() != String.class) {
                continue;
            }
            field.setAccessible(true);
            Object value = field.get(owner);
            if (value instanceof String && !((String) value).isEmpty()) {
                return (String) value;
            }
        }
        return "";
    }

    private static Method noArgMethod(Class<?> type, String... names) {
        for (String name : names) {
            for (Method method : allMethods(type)) {
                if (method.getName().equals(name) && method.getParameterCount() == 0) {
                    return method;
                }
            }
        }
        return null;
    }

    private static Field field(Class<?> type, String name) {
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                return cursor.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }

    private static Method[] allMethods(Class<?> type) {
        java.util.List<Method> methods = new java.util.ArrayList<>();
        Class<?> cursor = type;
        while (cursor != null) {
            java.util.Collections.addAll(methods, cursor.getDeclaredMethods());
            cursor = cursor.getSuperclass();
        }
        java.util.Collections.addAll(methods, type.getMethods());
        return methods.toArray(new Method[0]);
    }
}
