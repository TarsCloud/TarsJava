package com.qq.tars.aot;

/**
 * Detects whether the current execution is running inside a GraalVM Native Image
 * (either during image build time or native runtime).
 */
public final class NativeDetector {

    private static final String IMAGE_CODE_KEY = "org.graalvm.nativeimage.imagecode";
    private static final String IMAGE_CODE_BUILDTIME = "buildtime";
    private static final String IMAGE_CODE_RUNTIME = "runtime";

    private NativeDetector() {
    }

    /**
     * Returns {@code true} if running inside a GraalVM native image (build time or runtime).
     */
    public static boolean inNativeImage() {
        return System.getProperty(IMAGE_CODE_KEY) != null;
    }

    /**
     * Returns {@code true} during GraalVM native-image AOT build-time initialization.
     */
    public static boolean inNativeImageBuildTime() {
        return IMAGE_CODE_BUILDTIME.equals(System.getProperty(IMAGE_CODE_KEY));
    }

    /**
     * Returns {@code true} inside a compiled GraalVM native executable at runtime.
     */
    public static boolean inNativeImageRuntime() {
        return IMAGE_CODE_RUNTIME.equals(System.getProperty(IMAGE_CODE_KEY));
    }
}
