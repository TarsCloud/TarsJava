package com.qq.tars.rpc.netty;

import io.netty.channel.epoll.Epoll;
import io.netty.channel.kqueue.KQueue;

public final class NettyNativeTransportSelector {

    public enum Transport {
        EPOLL,
        KQUEUE,
        NIO
    }

    private NettyNativeTransportSelector() {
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
        return select(Epoll.isAvailable(), KQueue.isAvailable());
    }

    public static String unavailableCause() {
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
