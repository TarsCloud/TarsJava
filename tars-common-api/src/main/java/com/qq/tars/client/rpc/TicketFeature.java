package com.qq.tars.client.rpc;

import io.netty.channel.Channel;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;

public class TicketFeature extends CompletableFuture<Response> {
    public static final int DEFAULT_TICKET_NUMBER = -1;
    private Response response = null;
    private final Request request;
    private final Channel channel;
    private final int id;
    protected long timeout = 1000;
    private static final Map<Integer, TicketFeature> featureMap = new ConcurrentHashMap<>(1024);
    Future<?> timeoutFuture;

    public Future<?> getTimeoutFuture() {
        return timeoutFuture;
    }

    public void setTimeoutFuture(Future<?> timeoutFuture) {
        this.timeoutFuture = timeoutFuture;
    }


    public TicketFeature(Channel channel, Request request, long timeout) {
        this.request = request;
        this.timeout = timeout;
        this.channel = channel;
        this.id = request.getRequestId();
        featureMap.put(this.id, this);
    }


    public static TicketFeature createFeature(Channel channel, Request request, int timeout) {
        return new TicketFeature(channel, request, timeout);
    }

    public static TicketFeature getFeature(int requestId) {
        return featureMap.get(requestId);
    }

    public static TicketFeature removeFeature(int requestId) {
        return featureMap.remove(requestId);
    }

    public static void failChannelFeatures(Channel channel, Throwable cause) {
        if (channel == null) {
            return;
        }
        featureMap.entrySet().removeIf(entry -> {
            TicketFeature feature = entry.getValue();
            if (feature != null && feature.getChannel() == channel) {
                feature.completeExceptionally(cause);
                return true;
            }
            return false;
        });
    }

    public void received(Response response) {
        if (response == null) {
            throw new RuntimeException("response is null!");
        }
        this.response = response;
        this.complete(response);
    }

    public Response getResponse() {
        return response;
    }

    public void setResponse(Response response) {
        this.response = response;
    }

    public Request getRequest() {
        return request;
    }

    public Channel getChannel() {
        return channel;
    }

    public int getId() {
        return id;
    }

    public long getTimeout() {
        return timeout;
    }

    public void setTimeout(long timeout) {
        this.timeout = timeout;
    }


    public void cancel() {
        featureMap.remove(this.id, this);
        this.cancel(true);
    }
}
