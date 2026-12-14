package com.qq.tars.rpc.netty;

import io.netty.channel.epoll.Epoll;
import io.netty.channel.kqueue.KQueue;

public final class NettyNativeTransportSelector {

    public static final String FORCE_NATIVE_TRANSPORT_PROP = "tars.transport.native.force";

    public enum Transport {
        EPOLL,
        KQUEUE,
        NIO
    }

    private NettyNativeTransportSelector() {
    }

    static boolean isNativeImage() {
        return System.getProperty("org.graalvm.nativeimage.imagecode") != null;
    }

    static boolean isNativeTransportForced() {
        return Boolean.getBoolean(FORCE_NATIVE_TRANSPORT_PROP);
    }

    static Transport select(boolean epollAvailable, boolean kqueueAvailable) {
        if (epollAvailable) {
            return Transport.EPOLL;
        }
        if (kqueueAvailable) {
            return Transport.KQUEUE;
        }
        return Transport.NIO;
    }

    public static Transport current() {
        if (isNativeImage() && !isNativeTransportForced()) {
            return Transport.NIO;
        }
        return select(Epoll.isAvailable(), KQueue.isAvailable());
    }

    public static String unavailableCause() {
        if (isNativeImage() && !isNativeTransportForced()) {
            return "native transport disabled in GraalVM native image (set -D" + FORCE_NATIVE_TRANSPORT_PROP + "=true to override)";
        }
        Throwable epollCause = Epoll.unavailabilityCause();
        if (epollCause != null) {
            return "epoll unavailable: " + epollCause.getMessage();
        }
        Throwable kqueueCause = KQueue.unavailabilityCause();
        if (kqueueCause != null) {
            return "kqueue unavailable: " + kqueueCause.getMessage();
        }
        return "native transport unavailable";
    }
}
