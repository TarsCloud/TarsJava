package com.qq.tars.rpc.netty;

import io.netty.channel.epoll.Epoll;
import io.netty.channel.kqueue.KQueue;
import org.junit.Assert;
import org.junit.Test;

public class NettyNativeTransportSelectorTest {

    @Test
    public void testSelectEpollFirst() {
        Assert.assertEquals(NettyNativeTransportSelector.Transport.EPOLL,
                NettyNativeTransportSelector.select(true, true));
        Assert.assertEquals(NettyNativeTransportSelector.Transport.EPOLL,
                NettyNativeTransportSelector.select(true, false));
    }

    @Test
    public void testSelectKQueueWhenEpollUnavailable() {
        Assert.assertEquals(NettyNativeTransportSelector.Transport.KQUEUE,
                NettyNativeTransportSelector.select(false, true));
    }

    @Test
    public void testSelectNioFallback() {
        Assert.assertEquals(NettyNativeTransportSelector.Transport.NIO,
                NettyNativeTransportSelector.select(false, false));
    }

    @Test
    public void testCurrentTransportShouldMatchRuntimeAvailability() {
        NettyNativeTransportSelector.Transport expected = NettyNativeTransportSelector.select(
                Epoll.isAvailable(), KQueue.isAvailable());
        NettyNativeTransportSelector.Transport current = NettyNativeTransportSelector.current();
        Assert.assertEquals(expected, current);
        if (current == NettyNativeTransportSelector.Transport.NIO) {
            Assert.assertNotNull(NettyNativeTransportSelector.unavailableCause());
            Assert.assertFalse(NettyNativeTransportSelector.unavailableCause().isEmpty());
        }
    }

    @Test
    public void testNativeImageDefaultsToNioUnlessForced() {
        String prevImageCode = System.getProperty("org.graalvm.nativeimage.imagecode");
        String prevForce = System.getProperty(NettyNativeTransportSelector.FORCE_NATIVE_TRANSPORT_PROP);
        try {
            System.setProperty("org.graalvm.nativeimage.imagecode", "runtime");
            System.clearProperty(NettyNativeTransportSelector.FORCE_NATIVE_TRANSPORT_PROP);
            Assert.assertEquals(NettyNativeTransportSelector.Transport.NIO, NettyNativeTransportSelector.current());
            Assert.assertTrue(NettyNativeTransportSelector.unavailableCause().contains("native image"));

            System.setProperty(NettyNativeTransportSelector.FORCE_NATIVE_TRANSPORT_PROP, "true");
            NettyNativeTransportSelector.Transport expectedForced = NettyNativeTransportSelector.select(
                    Epoll.isAvailable(), KQueue.isAvailable());
            Assert.assertEquals(expectedForced, NettyNativeTransportSelector.current());
        } finally {
            if (prevImageCode == null) {
                System.clearProperty("org.graalvm.nativeimage.imagecode");
            } else {
                System.setProperty("org.graalvm.nativeimage.imagecode", prevImageCode);
            }
            if (prevForce == null) {
                System.clearProperty(NettyNativeTransportSelector.FORCE_NATIVE_TRANSPORT_PROP);
            } else {
                System.setProperty(NettyNativeTransportSelector.FORCE_NATIVE_TRANSPORT_PROP, prevForce);
            }
        }
    }
}
