package com.qq.tars.client.rpc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Request correlation shared by the Netty and Android transports. */
public final class PendingRequests<C, T extends PendingRequests.Entry<C>> {
    public interface Entry<C> {
        C getChannel();
        void fail(Throwable cause);
    }

    private final ConcurrentHashMap<Integer, T> requests;

    public PendingRequests(int capacity) {
        requests = new ConcurrentHashMap<>(capacity);
    }

    public void register(int id, T request) {
        if (requests.putIfAbsent(id, request) != null) {
            throw new IllegalStateException("Duplicate active TARS request id " + id);
        }
    }

    public T get(int id) { return requests.get(id); }
    public T remove(int id) { return requests.remove(id); }
    public boolean remove(int id, T expected) { return requests.remove(id, expected); }
    public int size() { return requests.size(); }

    public List<T> snapshot() { return new ArrayList<>(requests.values()); }

    public void failChannel(C channel, Throwable cause) {
        if (channel == null) return;
        for (T entry : requests.values()) {
            if (entry.getChannel() == channel) entry.fail(cause);
        }
    }
}
