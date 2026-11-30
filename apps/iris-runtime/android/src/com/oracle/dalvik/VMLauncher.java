package com.oracle.dalvik;

/** The JLI entry point provided by Amethyst 1.1.7. */
public final class VMLauncher {
    private VMLauncher() {}
    public static native int launchJVM(String[] args);
}
