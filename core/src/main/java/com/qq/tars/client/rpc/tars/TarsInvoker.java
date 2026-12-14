/**
 * Tencent is pleased to support the open source community by making Tars available.
 *
 * Copyright (C) 2016 THL A29 Limited, a Tencent company. All rights reserved.
 *
 * Licensed under the BSD 3-Clause License (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://opensource.org/licenses/BSD-3-Clause
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
 * CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package com.qq.tars.client.rpc.tars;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.rpc.RPCClient;
import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;
import com.qq.tars.client.rpc.ServantInvokeContext;
import com.qq.tars.client.rpc.ServantInvoker;
import com.qq.tars.client.rpc.TicketFeature;
import com.qq.tars.common.Filter;
import com.qq.tars.common.FilterChain;
import com.qq.tars.common.FilterKind;
import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.DyeingSwitch;
import com.qq.tars.context.TarsContext;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.exc.NotConnectedException;
import com.qq.tars.rpc.exc.ServerException;
import com.qq.tars.rpc.exc.TarsException;
import com.qq.tars.rpc.exc.TimeoutException;
import com.qq.tars.rpc.protocol.tars.TarsBodyReader;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.rpc.protocol.tars.support.TarsAbstractCallback;
import com.qq.tars.server.core.AppContextManager;
import com.qq.tars.support.stat.InvokeStatHelper;
import com.qq.tars.support.stat.ProxyStat;
import com.qq.tars.support.stat.ProxyStatBody;
import io.netty.util.HashedWheelTimer;
import io.netty.util.Timeout;

import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class TarsInvoker<T> extends ServantInvoker<T> {

    private static final byte[] EMPTY_BYTES = new byte[0];

    private static final class AsyncTimeoutTimerHolder {
        static final HashedWheelTimer INSTANCE = new HashedWheelTimer(
                r -> {
                    Thread t = new Thread(r, "tars-async-timeout-wheel");
                    t.setDaemon(true);
                    return t;
                },
                10, TimeUnit.MILLISECONDS, 512, false);
    }

    private static HashedWheelTimer asyncTimeoutTimer() {
        return AsyncTimeoutTimerHolder.INSTANCE;
    }

    private static final class MethodStatBodies {
        volatile ProxyStatBody succ;
        volatile ProxyStatBody exec;
        volatile ProxyStatBody timeout;
    }

    final List<Filter> filters;
    private final ProxyStat proxyStat;
    private final String urlHost;
    private final int urlPort;
    private final ConcurrentHashMap<String, MethodStatBodies> statBodyCache = new ConcurrentHashMap<>();
    private volatile String cachedMasterName;
    private volatile String cachedSlaveName;
    private volatile String cachedSlaveSetName;
    private volatile String cachedSlaveSetArea;
    private volatile String cachedSlaveSetID;

    public TarsInvoker(ServantProxyConfig config, Class<T> api, Url url, RPCClient[] clients) {
        super(config, api, url, clients);
        filters = AppContextManager.getInstance().getAppContext() == null
                ? null
                : AppContextManager.getInstance().getAppContext().getFilters(FilterKind.CLIENT);
        this.proxyStat = InvokeStatHelper.getInstance().addProxyStat(objName);
        this.urlHost = url.getHost();
        this.urlPort = url.getPort();
        this.cachedMasterName = config.getMasterName();
        this.cachedSlaveName = config.getSlaveName();
        this.cachedSlaveSetName = config.getSlaveSetName();
        this.cachedSlaveSetArea = config.getSlaveSetArea();
        this.cachedSlaveSetID = config.getSlaveSetID();
    }

    @Override
    public void setAvailable(boolean available) {
        super.setAvailable(available);
    }

    @Override
    protected Object doInvokeServant(final ServantInvokeContext inv) throws Throwable {
        if (TarsHelper.isPing(inv.getMethodName())) {
            invokePing(inv.getAttachments());
            return null;
        }
        throw new UnsupportedOperationException(
                "Reflective invocation is removed; invoke through generated static proxy / TarsProxyInvoker.");
    }

    @SuppressWarnings("unchecked")
    public <R> R invokeSync(String funcName, TarsBodyWriter writer, TarsBodyReader<R> reader,
                            Map<String, String> context) throws Throwable {
        if (TarsHelper.isPing(funcName)) {
            invokePing(context);
            return null;
        }
        final boolean recordStat = isStatEnabled();
        final long begin = recordStat ? System.currentTimeMillis() : 0L;
        int ret = Constants.INVOKE_STATUS_SUCC;
        try {
            RPCClient client = getClient();
            TarsServantRequest request = new TarsServantRequest();
            request.setVersion(TarsHelper.VERSION);
            request.setMessageType(isHashInvoke(context) ? TarsHelper.MESSAGETYPEHASH : TarsHelper.MESSAGETYPENULL);
            request.setPacketType(TarsHelper.NORMAL);
            request.setServantName(objName);
            request.setFunctionName(funcName);
            request.setApi(super.getApi());
            request.setBodyWriter(writer);
            request.setBodyReader(reader);
            request.setContext(context);
            int timeoutMs = config.getSyncTimeout() > 0 ? config.getSyncTimeout() : Constants.DEFAULT_SYNC_TIME;
            request.setTimeout(timeoutMs);
            request.setInvokeStatus(Request.InvokeStatus.SYNC_CALL);
            applyDyeing(request);

            CompletableFuture<Response> responseFuture = sendRequest(client, request, Request.InvokeStatus.SYNC_CALL);
            TarsServantResponse response = awaitSyncResponse(request, responseFuture, timeoutMs);
            ret = response.getRet() == TarsHelper.SERVERSUCCESS
                    ? Constants.INVOKE_STATUS_SUCC
                    : Constants.INVOKE_STATUS_EXEC;
            if (response.getRet() != TarsHelper.SERVERSUCCESS) {
                throw ServerException.makeException(response.getRet(), response.getRemark());
            }
            if (response.getCause() != null) {
                throw new TarsException(response.getCause());
            }
            return (R) response.getResult();
        } catch (Throwable e) {
            ret = classifyErrorStatus(e);
            throw e;
        } finally {
            recordCallOutcome(funcName, ret, recordStat, begin);
        }
    }

    public void invokePing(Map<String, String> context) throws Throwable {
        final boolean recordStat = isStatEnabled();
        final long begin = recordStat ? System.currentTimeMillis() : 0L;
        int ret = Constants.INVOKE_STATUS_SUCC;
        try {
            RPCClient client = getClient();
            TarsServantRequest request = new TarsServantRequest();
            request.setVersion(TarsHelper.VERSION);
            request.setMessageType(TarsHelper.MESSAGETYPENULL);
            request.setPacketType(TarsHelper.NORMAL);
            request.setServantName(objName);
            request.setFunctionName(Constants.TARS_PING);
            request.setData(EMPTY_BYTES);
            request.setContext(context);
            int timeoutMs = config.getSyncTimeout() > 0 ? config.getSyncTimeout() : Constants.DEFAULT_SYNC_TIME;
            request.setTimeout(timeoutMs);
            request.setInvokeStatus(Request.InvokeStatus.SYNC_CALL);
            CompletableFuture<Response> responseFuture = sendRequest(client, request, Request.InvokeStatus.SYNC_CALL);
            TarsServantResponse response = awaitSyncResponse(request, responseFuture, timeoutMs);
            if (response.getRet() != TarsHelper.SERVERSUCCESS) {
                ret = Constants.INVOKE_STATUS_EXEC;
                throw ServerException.makeException(response.getRet(), response.getRemark());
            }
        } catch (Throwable e) {
            ret = classifyErrorStatus(e);
            throw e;
        } finally {
            recordCallOutcome(Constants.TARS_PING, ret, recordStat, begin);
        }
    }

    public void invokeAsync(String realFuncName, TarsBodyWriter writer, TarsAbstractCallback callback,
                            Consumer<TarsInputStream> onSuccess, Map<String, String> context) throws Throwable {
        final RPCClient client = getClient();
        final TarsServantRequest request = new TarsServantRequest();
        request.setVersion(TarsHelper.VERSION);
        request.setMessageType(isHashInvoke(context) ? TarsHelper.MESSAGETYPEHASH : TarsHelper.MESSAGETYPENULL);
        request.setPacketType(callback == null ? TarsHelper.ONEWAY : TarsHelper.NORMAL);
        request.setServantName(objName);
        request.setFunctionName(realFuncName);
        request.setApi(super.getApi());
        request.setBodyWriter(writer);
        request.setAsyncSuccessHandler(onSuccess);
        request.setContext(context);
        int timeoutMs = config.getAsyncTimeout() > 0 ? config.getAsyncTimeout() : Constants.DEFAULT_ASYNC_TIME;
        request.setTimeout(timeoutMs);
        request.setInvokeStatus(Request.InvokeStatus.ASYNC_CALL);
        applyDyeing(request);

        if (callback == null) {
            client.sendOneWay(request);
            return;
        }

        final int requestId = request.getRequestId();
        final CompletableFuture<Response> future = sendRequest(client, request, Request.InvokeStatus.ASYNC_CALL);
        final AtomicBoolean callbackInvoked = new AtomicBoolean(false);
        final Timeout timeoutTask = future.isDone() ? null : asyncTimeoutTimer().newTimeout(timeout -> {
            if (callbackInvoked.compareAndSet(false, true)) {
                TicketFeature removed = TicketFeature.removeFeature(requestId);
                if (removed != null) {
                    removed.cancel(false);
                }
                callback.callback_expired();
            }
        }, timeoutMs, TimeUnit.MILLISECONDS);

        future.whenComplete((resp, err) -> {
            if (timeoutTask != null) {
                timeoutTask.cancel();
            }
            if (!callbackInvoked.compareAndSet(false, true)) {
                return;
            }
            if (err != null) {
                Throwable cause = (err instanceof CompletionException && err.getCause() != null) ? err.getCause() : err;
                callback.callback_exception(cause);
                return;
            }
            try {
                TarsServantResponse tarsResp = (TarsServantResponse) resp;
                if (tarsResp == null) {
                    callback.callback_exception(new TarsException("null response"));
                    return;
                }
                if (tarsResp.getRet() != TarsHelper.SERVERSUCCESS) {
                    callback.callback_exception(ServerException.makeException(tarsResp.getRet(), tarsResp.getRemark()));
                    return;
                }
                if (tarsResp.getCause() != null) {
                    callback.callback_exception(tarsResp.getCause());
                    return;
                }
                if (onSuccess != null) {
                    byte[] data = tarsResp.getData() != null ? tarsResp.getData() : EMPTY_BYTES;
                    TarsInputStream jis = new TarsInputStream(data);
                    Charset charset = tarsResp.getCharsetName() != null
                            ? tarsResp.getCharsetName()
                            : Constants.DEFAULT_CHARSET;
                    jis.setServerEncoding(charset);
                    onSuccess.accept(jis);
                }
            } catch (Throwable t) {
                callback.callback_exception(t);
            }
        });
    }

    @SuppressWarnings("unchecked")
    public <R> CompletableFuture<R> invokePromise(String realFuncName, TarsBodyWriter writer,
                                                  TarsBodyReader<R> reader, Map<String, String> context) throws Throwable {
        final RPCClient client = getClient();
        final TarsServantRequest request = new TarsServantRequest();
        request.setVersion(TarsHelper.VERSION);
        request.setMessageType(isHashInvoke(context) ? TarsHelper.MESSAGETYPEHASH : TarsHelper.MESSAGETYPENULL);
        request.setPacketType(TarsHelper.NORMAL);
        request.setServantName(objName);
        request.setFunctionName(realFuncName);
        request.setContext(context);
        request.setBodyWriter(writer);
        request.setBodyReader(reader);
        request.setInvokeStatus(Request.InvokeStatus.FUTURE_CALL);
        request.setApi(super.getApi());
        int timeoutMs = config.getAsyncTimeout() > 0 ? config.getAsyncTimeout() : Constants.DEFAULT_ASYNC_TIME;
        request.setTimeout(timeoutMs);
        applyDyeing(request);

        final int requestId = request.getRequestId();
        CompletableFuture<Response> tarsResponse = sendRequest(client, request, Request.InvokeStatus.FUTURE_CALL);
        CompletableFuture<R> resultFuture = new CompletableFuture<>();
        final Timeout timeoutTask = tarsResponse.isDone() ? null : asyncTimeoutTimer().newTimeout(timeout -> {
            if (resultFuture.completeExceptionally(
                    new TimeoutException(objName + "." + realFuncName + " timed out after " + timeoutMs + "ms"))) {
                TicketFeature removed = TicketFeature.removeFeature(requestId);
                if (removed != null) {
                    removed.cancel(false);
                }
            }
        }, timeoutMs, TimeUnit.MILLISECONDS);
        tarsResponse.whenComplete((tarsResponseObj, err) -> {
            if (timeoutTask != null) {
                timeoutTask.cancel();
            }
            if (err != null) {
                Throwable cause = (err instanceof CompletionException && err.getCause() != null) ? err.getCause() : err;
                resultFuture.completeExceptionally(cause);
                return;
            }
            TarsServantResponse tarsServantResponse = (TarsServantResponse) tarsResponseObj;
            if (tarsServantResponse == null) {
                resultFuture.completeExceptionally(new TarsException("null response"));
            } else if (tarsServantResponse.getRet() != TarsHelper.SERVERSUCCESS) {
                resultFuture.completeExceptionally(
                        ServerException.makeException(tarsServantResponse.getRet(), tarsServantResponse.getRemark()));
            } else if (tarsServantResponse.getCause() != null) {
                resultFuture.completeExceptionally(tarsServantResponse.getCause());
            } else {
                resultFuture.complete((R) tarsServantResponse.getResult());
            }
        });
        return resultFuture;
    }

    private int classifyErrorStatus(Throwable e) {
        if (e instanceof TimeoutException) {
            return Constants.INVOKE_STATUS_TIMEOUT;
        }
        if (e instanceof NotConnectedException) {
            return Constants.INVOKE_STATUS_NETCONNECTTIMEOUT;
        }
        return Constants.INVOKE_STATUS_EXEC;
    }

    private void recordCallOutcome(String methodName, int ret, boolean recordStat, long begin) {
        long now = System.currentTimeMillis();
        aliveStat.onCallFinished(ret, config, now);
        boolean alive = aliveStat.isAlive();
        if (!isDestroyed() && isAvailable() != alive) {
            setAvailable(alive);
        }
        if (recordStat && ret >= Constants.INVOKE_STATUS_SUCC && ret <= Constants.INVOKE_STATUS_TIMEOUT) {
            getCachedStatBody(methodName, ret).onCallFinished(now - begin, ret);
        }
    }

    private boolean isStatEnabled() {
        String stat = config.getStat();
        return stat != null && !stat.isEmpty();
    }

    private ProxyStatBody getCachedStatBody(String methodName, int ret) {
        String masterName = config.getMasterName();
        String slaveName = config.getSlaveName();
        String slaveSetName = config.getSlaveSetName();
        String slaveSetArea = config.getSlaveSetArea();
        String slaveSetID = config.getSlaveSetID();
        if (masterName != cachedMasterName
                || slaveName != cachedSlaveName
                || slaveSetName != cachedSlaveSetName
                || slaveSetArea != cachedSlaveSetArea
                || slaveSetID != cachedSlaveSetID) {
            refreshStatConfigSnapshot(masterName, slaveName, slaveSetName, slaveSetArea, slaveSetID);
        }
        MethodStatBodies slot = statBodyCache.get(methodName);
        if (slot == null) {
            slot = statBodyCache.computeIfAbsent(methodName, k -> new MethodStatBodies());
        }
        if (ret == Constants.INVOKE_STATUS_SUCC) {
            ProxyStatBody body = slot.succ;
            if (body == null) {
                body = proxyStat.getClientStatBody(masterName, slaveName, slaveSetName, slaveSetArea,
                        slaveSetID, methodName, urlHost, urlPort, ret);
                slot.succ = body;
            }
            return body;
        } else if (ret == Constants.INVOKE_STATUS_EXEC) {
            ProxyStatBody body = slot.exec;
            if (body == null) {
                body = proxyStat.getClientStatBody(masterName, slaveName, slaveSetName, slaveSetArea,
                        slaveSetID, methodName, urlHost, urlPort, ret);
                slot.exec = body;
            }
            return body;
        } else {
            ProxyStatBody body = slot.timeout;
            if (body == null) {
                body = proxyStat.getClientStatBody(masterName, slaveName, slaveSetName, slaveSetArea,
                        slaveSetID, methodName, urlHost, urlPort, ret);
                slot.timeout = body;
            }
            return body;
        }
    }

    private void refreshStatConfigSnapshot(String masterName, String slaveName, String slaveSetName,
                                           String slaveSetArea, String slaveSetID) {
        synchronized (statBodyCache) {
            if (masterName != cachedMasterName
                    || slaveName != cachedSlaveName
                    || slaveSetName != cachedSlaveSetName
                    || slaveSetArea != cachedSlaveSetArea
                    || slaveSetID != cachedSlaveSetID) {
                cachedMasterName = masterName;
                cachedSlaveName = slaveName;
                cachedSlaveSetName = slaveSetName;
                cachedSlaveSetArea = slaveSetArea;
                cachedSlaveSetID = slaveSetID;
                statBodyCache.clear();
            }
        }
    }

    private RPCClient getClient() {
        return clients.length == 1
                ? clients[0]
                : clients[(index.getAndIncrement() & Integer.MAX_VALUE) % clients.length];
    }

    private CompletableFuture<Response> sendRequest(RPCClient client, TarsServantRequest request,
                                                    Request.InvokeStatus invokeStatus) throws Throwable {
        if (filters == null || filters.isEmpty()) {
            return client.send(request);
        }
        FilterChain filterChain = new TarsClientFilterChain(filters, objName, FilterKind.CLIENT, client, invokeStatus);
        return filterChain.doFilter(request);
    }

    private void applyDyeing(TarsServantRequest request) {
        TarsContext ctx = TarsContext.peek();
        if (ctx == null) {
            return;
        }
        Boolean bDyeing = ctx.get(TarsContext.DYEING);
        if (bDyeing != null && bDyeing) {
            request.setMessageType(request.getMessageType() | TarsHelper.MESSAGETYPEDYED);
            HashMap<String, String> status = new HashMap<>(4);
            String routeKey = ctx.get(TarsContext.DYEING_KEY);
            String fileName = ctx.get(TarsContext.DYEING_FILENAME);
            status.put(DyeingSwitch.STATUS_DYED_KEY, routeKey == null ? "" : routeKey);
            status.put(DyeingSwitch.STATUS_DYED_FILENAME, fileName == null ? "" : fileName);
            request.setStatus(status);
        }
    }

    private TarsServantResponse awaitSyncResponse(TarsServantRequest request, CompletableFuture<Response> future,
                                                  int timeoutMs) throws Throwable {
        try {
            return (TarsServantResponse) future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            TicketFeature removed = TicketFeature.removeFeature(request.getRequestId());
            if (removed != null) {
                removed.cancel(false);
            }
            throw new TimeoutException(objName + "." + request.getFunctionName() + " timed out after " + timeoutMs + "ms", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause != null) {
                throw cause;
            }
            throw e;
        }
    }

    private boolean isHashInvoke(Map<String, String> context) {
        return context != null && !context.isEmpty() && context.containsKey(Constants.TARS_HASH);
    }
}
