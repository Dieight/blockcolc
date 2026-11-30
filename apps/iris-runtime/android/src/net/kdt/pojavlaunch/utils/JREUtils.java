package net.kdt.pojavlaunch.utils;

/** JNI entry points supplied by the unmodified Amethyst 1.1.7 Android library. */
public final class JREUtils {
    private JREUtils() {}
    public static native int chdir(String directory);
    public static native boolean dlopen(String path);
    public static native void setLdLibraryPath(String paths);
    public static native void setupBridgeWindow(Object surface);
    public static native void releaseBridgeWindow();
}
