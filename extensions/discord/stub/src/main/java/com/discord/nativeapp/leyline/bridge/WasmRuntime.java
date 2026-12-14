// SPDX-License-Identifier: AGPL-3.0-or-later

package com.discord.nativeapp.leyline.bridge;

public final class WasmRuntime {
    public interface Bridge {
        byte[] invoke(byte[] frame);

        void applyOps(byte[] ops, int length);

        void log(int level, String message);

        void turnFailed();
    }

    public static native long nativeCreateLinked(Bridge bridge);

    public static native long nativeCreateMapped(Bridge bridge, String path, long offset, long length);

    public static native long nativeCreatePrecompiled(Bridge bridge, String path);

    public static native void nativeDestroy(long handle);

    public static native boolean nativeDispatch(long handle, byte[] frame);
}
