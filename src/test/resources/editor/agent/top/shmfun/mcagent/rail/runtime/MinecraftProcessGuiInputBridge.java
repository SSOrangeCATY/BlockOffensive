package top.shmfun.mcagent.rail.runtime;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

final class MinecraftProcessGuiInputBridge {
    private static final String CLICK_METHOD = "minecraft_process_screen_mouse_clicked";
    private static final String DRAG_METHOD = "minecraft_process_screen_mouse_dragged";
    private static final String SCROLL_METHOD = "minecraft_process_screen_mouse_scrolled";
    private static final String TYPE_METHOD = "minecraft_process_screen_char_typed";
    private static final String KEY_METHOD = "minecraft_process_screen_key_event";
    private static final String MODERNUI_INVOKED_METHOD = "modernui_enqueue_input_event";

    private MinecraftProcessGuiInputBridge() {
    }

    static ClickResult click(int x, int y, int button) {
        try {
            Object minecraft = MinecraftProcessInputBridge.requireMinecraft();
            return MinecraftProcessInputBridge.onMinecraftThread(minecraft, () -> clickOnMinecraftThread(minecraft, x, y, button));
        } catch (Exception exception) {
            return clickFailure(CLICK_METHOD + "_unavailable", exception);
        }
    }

    static DragResult drag(int startX, int startY, int endX, int endY, int button, int steps) {
        int normalizedSteps = Math.max(1, steps);
        try {
            Object minecraft = MinecraftProcessInputBridge.requireMinecraft();
            return MinecraftProcessInputBridge.onMinecraftThread(
                    minecraft,
                    () -> dragOnMinecraftThread(minecraft, startX, startY, endX, endY, button, normalizedSteps)
            );
        } catch (Exception exception) {
            return dragFailure(DRAG_METHOD + "_unavailable", exception);
        }
    }

    static InputResult scroll(int x, int y, double delta) {
        try {
            Object minecraft = MinecraftProcessInputBridge.requireMinecraft();
            return MinecraftProcessInputBridge.onMinecraftThread(minecraft, () -> scrollOnMinecraftThread(minecraft, x, y, delta));
        } catch (Exception exception) {
            return inputFailure(SCROLL_METHOD + "_unavailable", exception);
        }
    }

    static InputResult type(String text, int modifiers) {
        if (text == null || text.isEmpty()) {
            return InputResult.notAttempted(TYPE_METHOD + "_skipped", "text_required");
        }
        try {
            Object minecraft = MinecraftProcessInputBridge.requireMinecraft();
            return MinecraftProcessInputBridge.onMinecraftThread(minecraft, () -> typeOnMinecraftThread(minecraft, text, modifiers));
        } catch (Exception exception) {
            return inputFailure(TYPE_METHOD + "_unavailable", exception);
        }
    }

    static InputResult key(int keyCode, int scanCode, int modifiers, String phase) {
        String normalizedPhase = normalizePhase(phase);
        if (normalizedPhase == null) {
            return InputResult.notAttempted(KEY_METHOD + "_skipped", "unsupported_phase");
        }
        try {
            Object minecraft = MinecraftProcessInputBridge.requireMinecraft();
            return MinecraftProcessInputBridge.onMinecraftThread(
                    minecraft,
                    () -> keyOnMinecraftThread(minecraft, keyCode, scanCode, modifiers, normalizedPhase)
            );
        } catch (Exception exception) {
            return inputFailure(KEY_METHOD + "_unavailable", exception);
        }
    }

    private static ClickResult clickOnMinecraftThread(Object minecraft, int x, int y, int button) throws Exception {
        Object screen = requireScreen(minecraft, CLICK_METHOD + "_unavailable");
        ModernUiInputDispatch modernUi = ModernUiInputDispatch.forScreen(screen);
        if (modernUi != null && modernUi.click(x, y, button)) {
            return ClickResult.sent(CLICK_METHOD, MODERNUI_INVOKED_METHOD, MODERNUI_INVOKED_METHOD, true, true, true);
        }
        invokeMouseMovedIfPresent(screen, x, y);
        Method mouseClicked = clickEventMethod(screen.getClass());
        Method mouseReleased = releaseEventMethod(screen.getClass());
        if (mouseClicked != null) {
            boolean pressed = invokeBoolean(screen, mouseClicked, (double) x, (double) y, button);
            boolean released = mouseReleased != null && invokeBoolean(screen, mouseReleased, (double) x, (double) y, button);
            return ClickResult.sent(CLICK_METHOD, mouseClicked.getName(), methodName(mouseReleased), pressed || released, pressed, released);
        }
        MouseButtonEventDispatch.ClickMethods eventClick = MouseButtonEventDispatch.clickMethods(screen.getClass());
        if (eventClick == null) {
            ModernUiInputDispatch hostedModernUi = ModernUiInputDispatch.forHostedDelegate(screen);
            if (hostedModernUi != null && hostedModernUi.click(x, y, button)) {
                return ClickResult.sent(CLICK_METHOD, MODERNUI_INVOKED_METHOD, MODERNUI_INVOKED_METHOD, true, true, true);
            }
            return ClickResult.blocked(CLICK_METHOD + "_unavailable", "mouse_clicked_method_unavailable");
        }
        boolean pressed = eventClick.click(screen, x, y, button, 0, false);
        boolean released = eventClick.release(screen, x, y, button, 0);
        return ClickResult.sent(CLICK_METHOD, eventClick.clickName(), eventClick.releaseName(), pressed || released, pressed, released);
    }

    private static DragResult dragOnMinecraftThread(Object minecraft, int startX, int startY, int endX, int endY, int button, int steps) throws Exception {
        Object screen = requireScreen(minecraft, DRAG_METHOD + "_unavailable");
        ModernUiInputDispatch modernUi = ModernUiInputDispatch.forScreen(screen);
        if (modernUi != null && modernUi.drag(startX, startY, endX, endY, button, steps)) {
            return DragResult.sent(
                    DRAG_METHOD,
                    MODERNUI_INVOKED_METHOD,
                    MODERNUI_INVOKED_METHOD,
                    MODERNUI_INVOKED_METHOD,
                    true,
                    true,
                    true,
                    true,
                    steps + 2
            );
        }
        invokeMouseMovedIfPresent(screen, startX, startY);
        Method mouseClicked = clickEventMethod(screen.getClass());
        Method mouseDragged = dragEventMethod(screen.getClass());
        Method mouseReleased = releaseEventMethod(screen.getClass());
        if (mouseClicked != null && mouseDragged != null && mouseReleased != null) {
            return dragWithDoubleMethods(screen, startX, startY, endX, endY, button, steps, mouseClicked, mouseDragged, mouseReleased);
        }

        MouseButtonEventDispatch.DragMethods eventDrag = MouseButtonEventDispatch.dragMethods(screen.getClass());
        if (eventDrag == null) {
            ModernUiInputDispatch hostedModernUi = ModernUiInputDispatch.forHostedDelegate(screen);
            if (hostedModernUi != null && hostedModernUi.drag(startX, startY, endX, endY, button, steps)) {
                return DragResult.sent(
                        DRAG_METHOD,
                        MODERNUI_INVOKED_METHOD,
                        MODERNUI_INVOKED_METHOD,
                        MODERNUI_INVOKED_METHOD,
                        true,
                        true,
                        true,
                        true,
                        steps + 2
                );
            }
            return DragResult.blocked(DRAG_METHOD + "_unavailable", missingDragMethodReason(mouseClicked, mouseDragged, mouseReleased));
        }
        return dragWithMouseButtonEvents(screen, startX, startY, endX, endY, button, steps, eventDrag);
    }

    private static DragResult dragWithDoubleMethods(
            Object screen,
            int startX,
            int startY,
            int endX,
            int endY,
            int button,
            int steps,
            Method mouseClicked,
            Method mouseDragged,
            Method mouseReleased
    ) throws ReflectiveOperationException {
        boolean pressed = invokeBoolean(screen, mouseClicked, (double) startX, (double) startY, button);
        boolean handled = false;
        double previousX = startX;
        double previousY = startY;
        for (int index = 1; index <= steps; index++) {
            double ratio = (double) index / (double) steps;
            double currentX = startX + ((endX - startX) * ratio);
            double currentY = startY + ((endY - startY) * ratio);
            invokeMouseMovedIfPresent(screen, currentX, currentY);
            handled |= invokeBoolean(screen, mouseDragged, currentX, currentY, button, currentX - previousX, currentY - previousY);
            previousX = currentX;
            previousY = currentY;
        }
        boolean released = invokeBoolean(screen, mouseReleased, (double) endX, (double) endY, button);
        return DragResult.sent(
                DRAG_METHOD,
                mouseClicked.getName(),
                mouseDragged.getName(),
                mouseReleased.getName(),
                handled || pressed || released,
                pressed,
                handled,
                released,
                steps
        );
    }

    private static DragResult dragWithMouseButtonEvents(
            Object screen,
            int startX,
            int startY,
            int endX,
            int endY,
            int button,
            int steps,
            MouseButtonEventDispatch.DragMethods eventDrag
    ) throws ReflectiveOperationException {
        boolean pressed = eventDrag.click(screen, startX, startY, button, 0, false);
        boolean handled = false;
        double previousX = startX;
        double previousY = startY;
        for (int index = 1; index <= steps; index++) {
            double ratio = (double) index / (double) steps;
            double currentX = startX + ((endX - startX) * ratio);
            double currentY = startY + ((endY - startY) * ratio);
            invokeMouseMovedIfPresent(screen, currentX, currentY);
            handled |= eventDrag.drag(screen, currentX, currentY, button, 0, currentX - previousX, currentY - previousY);
            previousX = currentX;
            previousY = currentY;
        }
        boolean released = eventDrag.release(screen, endX, endY, button, 0);
        return DragResult.sent(
                DRAG_METHOD,
                eventDrag.clickName(),
                eventDrag.dragName(),
                eventDrag.releaseName(),
                handled || pressed || released,
                pressed,
                handled,
                released,
                steps
        );
    }

    private static String missingDragMethodReason(Method mouseClicked, Method mouseDragged, Method mouseReleased) {
        if (mouseClicked == null) {
            return "mouse_clicked_method_unavailable";
        }
        if (mouseDragged == null) {
            return "mouse_dragged_method_unavailable";
        }
        if (mouseReleased == null) {
            return "mouse_released_method_unavailable";
        }
        return "mouse_drag_event_methods_unavailable";
    }

    private static Method clickEventMethod(Class<?> type) {
        return eventMethod(
                type,
                boolean.class,
                new Class<?>[]{double.class, double.class, int.class},
                "mouseClicked",
                "func_231044_a_",
                "func_231044_a",
                "func_73864_a",
                "method_25402",
                "m_6375_",
                "a"
        );
    }

    private static Method dragEventMethod(Class<?> type) {
        return eventMethod(
                type,
                boolean.class,
                new Class<?>[]{double.class, double.class, int.class, double.class, double.class},
                "mouseDragged",
                "method_25403",
                "m_7979_",
                "a"
        );
    }

    private static Method releaseEventMethod(Class<?> type) {
        return eventMethod(
                type,
                boolean.class,
                new Class<?>[]{double.class, double.class, int.class},
                "mouseReleased",
                "method_25406",
                "m_6348_",
                "b"
        );
    }

    private static InputResult scrollOnMinecraftThread(Object minecraft, int x, int y, double delta) throws Exception {
        Object screen = requireScreen(minecraft, SCROLL_METHOD + "_unavailable");
        ModernUiInputDispatch modernUi = ModernUiInputDispatch.forScreen(screen);
        if (modernUi != null && modernUi.scroll(x, y, delta)) {
            return InputResult.sent(SCROLL_METHOD, MODERNUI_INVOKED_METHOD, true, 1);
        }
        invokeMouseMovedIfPresent(screen, x, y);
        ScrollEventMethod mouseScrolled = scrollEventMethod(screen.getClass());
        if (mouseScrolled == null) {
            ModernUiInputDispatch hostedModernUi = ModernUiInputDispatch.forHostedDelegate(screen);
            if (hostedModernUi != null && hostedModernUi.scroll(x, y, delta)) {
                return InputResult.sent(SCROLL_METHOD, MODERNUI_INVOKED_METHOD, true, 1);
            }
            return InputResult.blocked(SCROLL_METHOD + "_unavailable", "mouse_scrolled_method_unavailable");
        }
        boolean handled = mouseScrolled.fourAxis
                ? invokeBoolean(screen, mouseScrolled.method, (double) x, (double) y, 0.0D, delta)
                : invokeBoolean(screen, mouseScrolled.method, (double) x, (double) y, delta);
        return InputResult.sent(SCROLL_METHOD, mouseScrolled.method.getName(), handled, 1);
    }

    private static InputResult typeOnMinecraftThread(Object minecraft, String text, int modifiers) throws Exception {
        Object screen = requireScreen(minecraft, TYPE_METHOD + "_unavailable");
        Method charTyped = eventMethod(
                screen.getClass(),
                boolean.class,
                new Class<?>[]{char.class, int.class},
                "charTyped",
                "func_231042_a_",
                "func_231042_a",
                "method_25400",
                "m_5534_",
                "a"
        );
        if (charTyped != null) {
            return typeWithCharacterMethod(screen, text, modifiers, charTyped);
        }
        KeyboardEventDispatch.CharacterMethods eventCharTyped = KeyboardEventDispatch.characterMethods(screen.getClass());
        if (eventCharTyped == null) {
            return InputResult.blocked(TYPE_METHOD + "_unavailable", "char_typed_method_unavailable");
        }
        return typeWithCharacterEvent(screen, text, modifiers, eventCharTyped);
    }

    private static InputResult typeWithCharacterMethod(Object screen, String text, int modifiers, Method charTyped)
            throws ReflectiveOperationException {
        int handledCount = 0;
        int emitted = 0;
        for (char character : text.toCharArray()) {
            if (invokeBoolean(screen, charTyped, character, modifiers)) {
                handledCount++;
            }
            emitted++;
        }
        return typedResult(charTyped.getName(), emitted, handledCount);
    }

    private static InputResult typeWithCharacterEvent(
            Object screen,
            String text,
            int modifiers,
            KeyboardEventDispatch.CharacterMethods charTyped
    ) throws ReflectiveOperationException {
        int handledCount = 0;
        int emitted = 0;
        for (char character : text.toCharArray()) {
            if (charTyped.type(screen, character, modifiers)) {
                handledCount++;
            }
            emitted++;
        }
        return typedResult(charTyped.methodName(), emitted, handledCount);
    }

    private static InputResult typedResult(String invokedMethod, int emitted, int handledCount) {
        boolean handled = emitted > 0 && handledCount == emitted;
        String reason = !handled && handledCount > 0 ? "partial_text_input" : "";
        return InputResult.sent(TYPE_METHOD, invokedMethod, handled, emitted, handledCount, reason);
    }

    private static InputResult keyOnMinecraftThread(Object minecraft, int keyCode, int scanCode, int modifiers, String phase) throws Exception {
        Object screen = MinecraftProcessInputBridge.currentScreen(minecraft);
        if (screen == null) {
            if (keyCode != 256 || modifiers != 0 || !"press".equals(phase)) {
                throw new ScreenRequiredException(KEY_METHOD + "_unavailable", "screen_required");
            }
            MinecraftReflectionProbe.Snapshot snapshot = MinecraftReflectionProbe.snapshot();
            if (MinecraftReflectionProbe.minecraftInstance() != minecraft || !snapshot.worldPresent() || !snapshot.playerPresent()) {
                return InputResult.blocked("minecraft_process_pause_menu_api_unavailable", "pause_menu_requires_world_and_player");
            }
            Method pauseGame;
            try {
                pauseGame = minecraft.getClass().getDeclaredMethod("pauseGame", boolean.class);
            } catch (NoSuchMethodException missing) {
                return InputResult.blocked("minecraft_process_pause_menu_api_unavailable", "pause_game_method_unavailable");
            }
            if (pauseGame.getReturnType() != void.class || java.lang.reflect.Modifier.isStatic(pauseGame.getModifiers())) {
                return InputResult.blocked("minecraft_process_pause_menu_api_unavailable", "pause_game_signature_mismatch");
            }
            pauseGame.setAccessible(true);
            pauseGame.invoke(minecraft, false);
            Object opened = MinecraftProcessInputBridge.currentScreen(minecraft);
            boolean handled = opened != null && opened.getClass().getName().equals("net.minecraft.client.gui.screens.PauseScreen");
            return InputResult.sent("minecraft_process_pause_menu_api", pauseGame.getName(), handled, 1,
                    handled ? 1 : 0, handled ? "" : "pause_screen_not_opened");
        }
        Method method = keyEventMethod(screen.getClass(), phase);
        if (method != null) {
            boolean handled = invokeBoolean(screen, method, keyCode, scanCode, modifiers);
            return InputResult.sent(KEY_METHOD, method.getName(), handled, 1);
        }
        KeyboardEventDispatch.KeyMethods eventKey = KeyboardEventDispatch.keyMethods(screen.getClass(), phase);
        if (eventKey == null) {
            return InputResult.blocked(KEY_METHOD + "_unavailable", phase + "_method_unavailable");
        }
        boolean handled = eventKey.invoke(screen, keyCode, scanCode, modifiers);
        return InputResult.sent(KEY_METHOD, eventKey.methodName(), handled, 1);
    }

    private static Method keyEventMethod(Class<?> screenType, String phase) {
        return "release".equals(phase)
                ? eventMethod(
                screenType,
                boolean.class,
                new Class<?>[]{int.class, int.class, int.class},
                "keyReleased",
                "func_231045_a_",
                "func_231045_a",
                "method_25405",
                "m_7920_",
                "b"
        )
                : eventMethod(
                screenType,
                boolean.class,
                new Class<?>[]{int.class, int.class, int.class},
                "keyPressed",
                "func_231046_a_",
                "func_231046_a",
                "method_25404",
                "m_7933_",
                "a"
        );
    }

    private static Object requireScreen(Object minecraft, String inputMethod) throws Exception {
        Object screen = MinecraftProcessInputBridge.currentScreen(minecraft);
        if (screen == null) {
            throw new ScreenRequiredException(inputMethod, "screen_required");
        }
        return screen;
    }

    private static void invokeMouseMovedIfPresent(Object screen, double x, double y) {
        Method mouseMoved = eventMethod(
                screen.getClass(),
                void.class,
                new Class<?>[]{double.class, double.class},
                "mouseMoved",
                "m_94757_"
        );
        if (mouseMoved == null) {
            return;
        }
        try {
            invokeVoid(screen, mouseMoved, x, y);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Mouse move is best-effort only. Scroll/click dispatch should still continue.
        }
    }

    private static ScrollEventMethod scrollEventMethod(Class<?> type) {
        Method threeAxis = eventMethod(
                type,
                boolean.class,
                new Class<?>[]{double.class, double.class, double.class},
                "mouseScrolled",
                "func_231043_a_",
                "func_231043_a",
                "method_25401",
                "m_6050_",
                "a"
        );
        if (threeAxis != null) {
            return new ScrollEventMethod(threeAxis, false);
        }
        Method fourAxis = eventMethod(
                type,
                boolean.class,
                new Class<?>[]{double.class, double.class, double.class, double.class},
                "mouseScrolled",
                "func_231043_a_",
                "func_231043_a",
                "method_25401",
                "m_6050_",
                "a"
        );
        if (fourAxis != null) {
            return new ScrollEventMethod(fourAxis, true);
        }
        return null;
    }

    private static Method eventMethod(Class<?> type, Class<?> returnType, Class<?>[] parameters, String... names) {
        for (String name : names) {
            Method method = declaredMethod(type, name, parameters);
            if (method != null && method.getReturnType() == returnType) {
                return method;
            }
        }
        Class<?> cursor = type;
        while (cursor != null) {
            for (Method method : cursor.getDeclaredMethods()) {
                if (method.getReturnType() != returnType) {
                    continue;
                }
                if (!parameterTypesMatch(method.getParameterTypes(), parameters)) {
                    continue;
                }
                if (looksLikeObfuscatedEvent(method.getName())) {
                    return method;
                }
            }
            cursor = cursor.getSuperclass();
        }
        Method interfaceMethod = interfaceEventMethod(type, returnType, parameters, new HashSet<>());
        if (interfaceMethod != null) {
            return interfaceMethod;
        }
        return null;
    }

    private static Method declaredMethod(Class<?> type, String name, Class<?>[] parameters) {
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                return cursor.getDeclaredMethod(name, parameters);
            } catch (NoSuchMethodException ignored) {
                Method interfaceMethod = declaredInterfaceMethod(cursor, name, parameters, new HashSet<>());
                if (interfaceMethod != null) {
                    return interfaceMethod;
                }
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }

    private static Method declaredInterfaceMethod(Class<?> type, String name, Class<?>[] parameters, Set<Class<?>> seen) {
        if (type == null) {
            return null;
        }
        for (Class<?> iface : type.getInterfaces()) {
            if (!seen.add(iface)) {
                continue;
            }
            try {
                return iface.getDeclaredMethod(name, parameters);
            } catch (NoSuchMethodException ignored) {
                Method nested = declaredInterfaceMethod(iface, name, parameters, seen);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static Method interfaceEventMethod(Class<?> type, Class<?> returnType, Class<?>[] parameters, Set<Class<?>> seen) {
        if (type == null) {
            return null;
        }
        for (Class<?> iface : type.getInterfaces()) {
            if (!seen.add(iface)) {
                continue;
            }
            for (Method method : iface.getDeclaredMethods()) {
                if (method.getReturnType() != returnType) {
                    continue;
                }
                if (!parameterTypesMatch(method.getParameterTypes(), parameters)) {
                    continue;
                }
                if (looksLikeObfuscatedEvent(method.getName())) {
                    return method;
                }
            }
            Method nested = interfaceEventMethod(iface, returnType, parameters, seen);
            if (nested != null) {
                return nested;
            }
        }
        return interfaceEventMethod(type.getSuperclass(), returnType, parameters, seen);
    }

    private static boolean parameterTypesMatch(Class<?>[] actual, Class<?>[] expected) {
        if (actual.length != expected.length) {
            return false;
        }
        for (int index = 0; index < actual.length; index++) {
            if (actual[index] != expected[index]) {
                return false;
            }
        }
        return true;
    }

    private static boolean looksLikeObfuscatedEvent(String name) {
        return name.length() <= 3
                || name.startsWith("m_")
                || name.startsWith("method_")
                || name.startsWith("func_");
    }

    private static boolean invokeBoolean(Object owner, Method method, Object... arguments) throws ReflectiveOperationException {
        method.setAccessible(true);
        return Boolean.TRUE.equals(method.invoke(owner, arguments));
    }

    private static void invokeVoid(Object owner, Method method, Object... arguments) throws ReflectiveOperationException {
        method.setAccessible(true);
        method.invoke(owner, arguments);
    }

    private static String normalizePhase(String phase) {
        String normalized = phase == null ? "press" : phase.trim().toLowerCase();
        if ("press".equals(normalized) || "release".equals(normalized)) {
            return normalized;
        }
        return null;
    }

    private static ClickResult clickFailure(String inputMethod, Exception exception) {
        Throwable root = rootCause(exception);
        if (root instanceof ScreenRequiredException) {
            ScreenRequiredException missing = (ScreenRequiredException) root;
            return ClickResult.blocked(missing.inputMethod, missing.reason);
        }
        return ClickResult.blocked(inputMethod, failureReason(root));
    }

    private static InputResult inputFailure(String inputMethod, Exception exception) {
        Throwable root = rootCause(exception);
        if (root instanceof ScreenRequiredException) {
            ScreenRequiredException missing = (ScreenRequiredException) root;
            return InputResult.blocked(missing.inputMethod, missing.reason);
        }
        return InputResult.blocked(inputMethod, failureReason(root));
    }

    private static DragResult dragFailure(String inputMethod, Exception exception) {
        Throwable root = rootCause(exception);
        if (root instanceof ScreenRequiredException) {
            ScreenRequiredException missing = (ScreenRequiredException) root;
            return DragResult.blocked(missing.inputMethod, missing.reason);
        }
        return DragResult.blocked(inputMethod, failureReason(root));
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable cursor = throwable;
        while ((cursor instanceof InvocationTargetException) && cursor.getCause() != null) {
            cursor = cursor.getCause();
        }
        return cursor;
    }

    private static String failureReason(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getSimpleName()
                + (message == null || message.isEmpty() ? "" : ":" + message);
    }

    private static String methodName(Method method) {
        return method == null ? "" : method.getName();
    }

    private static final class ScrollEventMethod {
        private final Method method;
        private final boolean fourAxis;

        private ScrollEventMethod(Method method, boolean fourAxis) {
            this.method = method;
            this.fourAxis = fourAxis;
        }
    }

    static class InputResult {
        final boolean inputAttempted;
        final boolean inputSent;
        final boolean handled;
        final String inputMethod;
        final String invokedMethod;
        final String reason;
        final int emittedCount;
        final int handledCount;

        private InputResult(
                boolean inputAttempted,
                boolean inputSent,
                boolean handled,
                String inputMethod,
                String invokedMethod,
                String reason,
                int emittedCount,
                int handledCount
        ) {
            this.inputAttempted = inputAttempted;
            this.inputSent = inputSent;
            this.handled = handled;
            this.inputMethod = inputMethod;
            this.invokedMethod = invokedMethod == null ? "" : invokedMethod;
            this.reason = reason == null ? "" : reason;
            this.emittedCount = emittedCount;
            this.handledCount = handledCount;
        }

        static InputResult sent(String inputMethod, String invokedMethod, boolean handled, int emittedCount) {
            return sent(inputMethod, invokedMethod, handled, emittedCount, handled ? emittedCount : 0, "");
        }

        static InputResult sent(
                String inputMethod,
                String invokedMethod,
                boolean handled,
                int emittedCount,
                int handledCount,
                String reason
        ) {
            return new InputResult(true, true, handled, inputMethod, invokedMethod, reason, emittedCount, handledCount);
        }

        static InputResult blocked(String inputMethod, String reason) {
            return new InputResult(true, false, false, inputMethod, "", reason, 0, 0);
        }

        static InputResult notAttempted(String inputMethod, String reason) {
            return new InputResult(false, false, false, inputMethod, "", reason, 0, 0);
        }

        String diagnosticJson() {
            return "{"
                    + "\"handled\":" + this.handled + ","
                    + "\"invoked_method\":\"" + MinimalRailRuntime.json(this.invokedMethod) + "\","
                    + "\"reason\":\"" + MinimalRailRuntime.json(this.reason) + "\","
                    + "\"input_attempted\":" + this.inputAttempted + ","
                    + "\"input_sent\":" + this.inputSent + ","
                    + "\"physical_desktop_input_allowed\":false,"
                    + "\"emitted_count\":" + this.emittedCount + ","
                    + "\"handled_count\":" + this.handledCount
                    + "}";
        }
    }

    static final class ClickResult extends InputResult {
        private final String releaseInvokedMethod;
        private final boolean pressed;
        private final boolean released;

        private ClickResult(
                boolean inputAttempted,
                boolean inputSent,
                boolean handled,
                String inputMethod,
                String invokedMethod,
                String reason,
                String releaseInvokedMethod,
                boolean pressed,
                boolean released
        ) {
            super(inputAttempted, inputSent, handled, inputMethod, invokedMethod, reason, inputSent ? 1 : 0, handled ? 1 : 0);
            this.releaseInvokedMethod = releaseInvokedMethod == null ? "" : releaseInvokedMethod;
            this.pressed = pressed;
            this.released = released;
        }

        static ClickResult sent(
                String inputMethod,
                String invokedMethod,
                String releaseInvokedMethod,
                boolean handled,
                boolean pressed,
                boolean released
        ) {
            return new ClickResult(true, true, handled, inputMethod, invokedMethod, "", releaseInvokedMethod, pressed, released);
        }

        static ClickResult blocked(String inputMethod, String reason) {
            return new ClickResult(true, false, false, inputMethod, "", reason, "", false, false);
        }

        static ClickResult notAttempted(String reason) {
            return new ClickResult(false, false, false, CLICK_METHOD + "_skipped", "", reason, "", false, false);
        }

        @Override
        String diagnosticJson() {
            return "{"
                    + "\"handled\":" + this.handled + ","
                    + "\"invoked_method\":\"" + MinimalRailRuntime.json(this.invokedMethod) + "\","
                    + "\"release_invoked_method\":\"" + MinimalRailRuntime.json(this.releaseInvokedMethod) + "\","
                    + "\"reason\":\"" + MinimalRailRuntime.json(this.reason) + "\","
                    + "\"input_attempted\":" + this.inputAttempted + ","
                    + "\"input_sent\":" + this.inputSent + ","
                    + "\"pressed\":" + this.pressed + ","
                    + "\"released\":" + this.released + ","
                    + "\"physical_desktop_input_allowed\":false,"
                    + "\"emitted_count\":" + this.emittedCount + ","
                    + "\"handled_count\":" + this.handledCount
                    + "}";
        }
    }

    static final class DragResult extends InputResult {
        final String pressInvokedMethod;
        final String releaseInvokedMethod;
        final boolean pressed;
        final boolean dragged;
        final boolean released;

        private DragResult(
                boolean inputAttempted,
                boolean inputSent,
                boolean handled,
                String inputMethod,
                String invokedMethod,
                String reason,
                int emittedCount,
                String pressInvokedMethod,
                String releaseInvokedMethod,
                boolean pressed,
                boolean dragged,
                boolean released
        ) {
            super(
                    inputAttempted,
                    inputSent,
                    handled,
                    inputMethod,
                    invokedMethod,
                    reason,
                    emittedCount,
                    handled ? emittedCount : 0
            );
            this.pressInvokedMethod = pressInvokedMethod == null ? "" : pressInvokedMethod;
            this.releaseInvokedMethod = releaseInvokedMethod == null ? "" : releaseInvokedMethod;
            this.pressed = pressed;
            this.dragged = dragged;
            this.released = released;
        }

        static DragResult sent(
                String inputMethod,
                String pressInvokedMethod,
                String dragInvokedMethod,
                String releaseInvokedMethod,
                boolean handled,
                boolean pressed,
                boolean dragged,
                boolean released,
                int steps
        ) {
            return new DragResult(
                    true,
                    true,
                    handled,
                    inputMethod,
                    dragInvokedMethod,
                    "",
                    Math.max(steps, 0) + 2,
                    pressInvokedMethod,
                    releaseInvokedMethod,
                    pressed,
                    dragged,
                    released
            );
        }

        static DragResult blocked(String inputMethod, String reason) {
            return new DragResult(true, false, false, inputMethod, "", reason, 0, "", "", false, false, false);
        }

        @Override
        String diagnosticJson() {
            return "{"
                    + "\"handled\":" + this.handled + ","
                    + "\"invoked_method\":\"" + MinimalRailRuntime.json(this.invokedMethod) + "\","
                    + "\"press_invoked_method\":\"" + MinimalRailRuntime.json(this.pressInvokedMethod) + "\","
                    + "\"release_invoked_method\":\"" + MinimalRailRuntime.json(this.releaseInvokedMethod) + "\","
                    + "\"reason\":\"" + MinimalRailRuntime.json(this.reason) + "\","
                    + "\"input_attempted\":" + this.inputAttempted + ","
                    + "\"input_sent\":" + this.inputSent + ","
                    + "\"pressed\":" + this.pressed + ","
                    + "\"dragged\":" + this.dragged + ","
                    + "\"released\":" + this.released + ","
                    + "\"physical_desktop_input_allowed\":false,"
                    + "\"emitted_count\":" + this.emittedCount + ","
                    + "\"handled_count\":" + this.handledCount
                    + "}";
        }
    }

    private static final class ScreenRequiredException extends Exception {
        private static final long serialVersionUID = 1L;
        private final String inputMethod;
        private final String reason;

        private ScreenRequiredException(String inputMethod, String reason) {
            super(reason);
            this.inputMethod = inputMethod;
            this.reason = reason;
        }
    }
}
