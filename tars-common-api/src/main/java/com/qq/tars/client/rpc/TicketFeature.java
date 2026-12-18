package com.qq.tars.client.rpc;

import io.netty.channel.Channel;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

public class TicketFeature extends CompletableFuture<Response> implements PendingRequests.Entry<Channel> {
    public static final int DEFAULT_TICKET_NUMBER = -1;
    private Response response = null;
    private final Request request;
    private final Channel channel;
    private final int id;
    protected long timeout = 1000;
    private static final PendingRequests<Channel, TicketFeature> featureMap = new PendingRequests<>(1024);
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
        featureMap.register(this.id, this);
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
        featureMap.failChannel(channel, cause);
    }

    @Override public void fail(Throwable cause) {
        if (featureMap.remove(id, this)) completeExceptionally(cause);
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
