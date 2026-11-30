package org.lwjgl.glfw;

/** Android side of the Amethyst GLFW binding. Scene interaction and keyboard
 * focus belong to the host; clipboard and gamepad are not shared with the VM. */
public final class CallbackBridge {
    public static volatile float densityDpi = 160f;
    private CallbackBridge() {}

    public static String accessAndroidClipboard(int action, String text) { return ""; }
    public static void onGrabStateChanged(boolean grabbed) {}
    public static void onDirectInputEnable() {}
    public static float getAndroidDPI() { return densityDpi; }
    public static boolean notifyLauncher(int type, int[] values) { return false; }

    public static native void nativeSetUseInputStackQueue(boolean value);
    public static native boolean nativeSendChar(char c);
    public static native boolean nativeSendCharMods(char c, int mods);
    public static native void nativeSendKey(int key, int scancode, int action, int mods);
    public static native void nativeSendCursorPos(float x, float y);
    public static native void nativeSendMouseButton(int button, int action, int mods);
    public static native void nativeSendScroll(double x, double y);
    public static native void nativeSendScreenSize(int width, int height);
}
