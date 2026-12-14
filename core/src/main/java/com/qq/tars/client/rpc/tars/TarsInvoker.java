/**
 * Tencent is pleased to support the open source community by making Tars available.
 * <p>
 * Copyright (C) 2016 THL A29 Limited, a Tencent company. All rights reserved.
 * <p>
 * Licensed under the BSD 3-Clause License (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 * <p>
 * https://opensource.org/licenses/BSD-3-Clause
 * <p>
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
import com.qq.tars.protocol.tars.support.TarsMethodInfo;
import com.qq.tars.protocol.tars.support.TarsMethodParameterInfo;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.exc.NotConnectedException;
import com.qq.tars.rpc.exc.ServerException;
import com.qq.tars.rpc.exc.TarsException;
import com.qq.tars.rpc.exc.TimeoutException;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.rpc.protocol.tars.support.AnalystManager;
import com.qq.tars.rpc.protocol.tars.support.TarsAbstractCallback;
import com.qq.tars.server.core.AppContextManager;
import com.qq.tars.support.stat.InvokeStatHelper;
import com.qq.tars.support.stat.ProxyStat;
import com.qq.tars.support.stat.ProxyStatBody;
import io.netty.util.HashedWheelTimer;
import io.netty.util.Timeout;

import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class TarsInvoker<T> extends ServantInvoker<T> {

    private static final byte[] EMPTY_BYTES = new byte[0];
    private static final Object[] EMPTY_OBJECT_ARRAY = new Object[0];
    private static final TarsMethodParameterInfo[] EMPTY_PARAM_INFO_ARRAY = new TarsMethodParameterInfo[0];

    private static final HashedWheelTimer ASYNC_TIMEOUT_TIMER = new HashedWheelTimer(
            r -> {
                Thread t = new Thread(r, "tars-async-timeout-wheel");
                t.setDaemon(true);
                return t;
            },
            10, TimeUnit.MILLISECONDS, 512, false);

    private static final ClassValue<ConcurrentHashMap<String, Method>> CALLBACK_METHOD_CACHE =
            new ClassValue<ConcurrentHashMap<String, Method>>() {
                @Override
                protected ConcurrentHashMap<String, Method> computeValue(Class<?> type) {
                    return new ConcurrentHashMap<>(4);
                }
            };

    private static final class SyncCallbackMeta {
        final TarsMethodParameterInfo returnInfo;
        final TarsMethodParameterInfo[] holderParams;
        final int argCount;
        final String cbMethodName;
        final String cbCacheKey;

        SyncCallbackMeta(String realFuncName, TarsMethodInfo syncInfo) {
            TarsMethodParameterInfo ret = syncInfo.getReturnInfo();
            this.returnInfo = (ret != null && Void.TYPE != ret.getType()) ? ret : null;
            List<TarsMethodParameterInfo> params = syncInfo.getParametersList();
            int holderCount = 0;
            if (params != null) {
                for (TarsMethodParameterInfo p : params) {
                    if (TarsHelper.isHolder(p.getAnnotations())) {
                        holderCount++;
                    }
                }
            }
            if (holderCount == 0) {
                this.holderParams = EMPTY_PARAM_INFO_ARRAY;
            } else {
                TarsMethodParameterInfo[] holders = new TarsMethodParameterInfo[holderCount];
                int idx = 0;
                for (TarsMethodParameterInfo p : params) {
                    if (TarsHelper.isHolder(p.getAnnotations())) {
                        holders[idx++] = p;
                    }
                }
                this.holderParams = holders;
            }
            this.argCount = (this.returnInfo != null ? 1 : 0) + holderCount;
            this.cbMethodName = "callback_" + realFuncName;
            this.cbCacheKey = this.cbMethodName + "#" + this.argCount;
        }
    }

    private static final class MethodStatBodies {
        volatile ProxyStatBody succ;
        volatile ProxyStatBody exec;
        volatile ProxyStatBody timeout;
    }

    final List<Filter> filters;
    private final Map<Method, TarsMethodInfo> methodInfoMap;
    private final Map<String, SyncCallbackMeta> syncCallbackMetaMap;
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
        filters = AppContextManager.getInstance().getAppContext() == null ? null : AppContextManager.getInstance().getAppContext().getFilters(FilterKind.CLIENT);
        Map<Method, TarsMethodInfo> map = AnalystManager.getInstance().getMethodMap(api);
        if (map == null) {
            AnalystManager.getInstance().registry(api, objName);
            map = AnalystManager.getInstance().getMethodMap(api);
        }
        this.methodInfoMap = map;
        this.syncCallbackMetaMap = buildSyncCallbackMetaMap(map);
        this.proxyStat = InvokeStatHelper.getInstance().addProxyStat(objName);
        this.urlHost = url.getHost();
        this.urlPort = url.getPort();
        this.cachedMasterName = config.getMasterName();
        this.cachedSlaveName = config.getSlaveName();
        this.cachedSlaveSetName = config.getSlaveSetName();
        this.cachedSlaveSetArea = config.getSlaveSetArea();
        this.cachedSlaveSetID = config.getSlaveSetID();
    }

    private static Map<String, SyncCallbackMeta> buildSyncCallbackMetaMap(Map<Method, TarsMethodInfo> methodMap) {
        if (methodMap == null || methodMap.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, TarsMethodInfo> syncInfos = new HashMap<>();
        Map<String, Boolean> nonContextChosen = new HashMap<>();
        for (Map.Entry<Method, TarsMethodInfo> entry : methodMap.entrySet()) {
            String name = entry.getKey().getName();
            TarsMethodInfo info = entry.getValue();
            boolean hasContext = false;
            List<TarsMethodParameterInfo> params = info.getParametersList();
            if (params != null) {
                for (TarsMethodParameterInfo p : params) {
                    if (TarsHelper.isContext(p.getAnnotations())) {
                        hasContext = true;
                        break;
                    }
                }
            }
            if (!hasContext) {
                syncInfos.put(name, info);
                nonContextChosen.put(name, Boolean.TRUE);
            } else if (!Boolean.TRUE.equals(nonContextChosen.get(name))) {
                syncInfos.put(name, info);
            }
        }
        Map<String, SyncCallbackMeta> result = new HashMap<>(syncInfos.size() * 2);
        for (Map.Entry<String, TarsMethodInfo> entry : syncInfos.entrySet()) {
            result.put(entry.getKey(), new SyncCallbackMeta(entry.getKey(), entry.getValue()));
        }
        return result;
    }

    @Override
    public void setAvailable(boolean available) {
        super.setAvailable(available);
    }

    protected Object doInvokeServant(final ServantInvokeContext inv) throws Throwable {
        final boolean isNormal = inv.isNormal();
        final boolean recordStat = isNormal && isStatEnabled();
        final long begin = recordStat ? System.currentTimeMillis() : 0L;
        int ret = Constants.INVOKE_STATUS_SUCC;
        try {
            if (TarsHelper.isPing(inv.getMethodName())) {
                invokePing(inv.getAttachments());
                return null;
            }
            Method method;
            TarsMethodInfo methodInfo = null;
            String realFuncName = null;
            if (inv instanceof TarsInvokeContext) {
                TarsInvokeContext tarsInv = (TarsInvokeContext) inv;
                method = tarsInv.getMethod();
                methodInfo = tarsInv.getMethodInfo();
                realFuncName = tarsInv.getRealFunctionName();
            } else {
                method = getApi().getMethod(inv.getMethodName(), inv.getParameterTypes());
            }
            if (methodInfo == null) {
                methodInfo = getMethodInfo(method);
            }
            if (inv.isPromiseFuture()) {
                if (realFuncName == null) {
                    realFuncName = method.getName().substring(Constants.TARS_METHOD_PROMISE_START_WITH.length());
                }
                return invokeWithPromiseFuture(realFuncName, methodInfo, inv.getArguments(), inv.getAttachments());
            } else if (inv.isAsync()) {
                if (realFuncName == null) {
                    realFuncName = method.getName().substring(Constants.TARS_METHOD_ASYNC_START_WITH.length());
                }
                invokeWithAsync(realFuncName, methodInfo, inv.getArguments(), inv.getAttachments());
                return null;
            } else {
                if (realFuncName == null) {
                    realFuncName = method.getName();
                }
                TarsServantResponse response = invokeWithSync(realFuncName, methodInfo, inv.getArguments(), inv.getAttachments());
                ret = response.getRet() == TarsHelper.SERVERSUCCESS ? Constants.INVOKE_STATUS_SUCC : Constants.INVOKE_STATUS_EXEC;
                if (response.getRet() != TarsHelper.SERVERSUCCESS) {
                    throw ServerException.makeException(response.getRet(), response.getRemark());
                }
                if (response.getCause() != null) {
                    throw new TarsException(response.getCause());
                }
                return response.getResult();
            }
        } catch (Throwable e) {
            if (e instanceof TimeoutException) {
                ret = Constants.INVOKE_STATUS_TIMEOUT;
            } else if (e instanceof NotConnectedException) {
                ret = Constants.INVOKE_STATUS_NETCONNECTTIMEOUT;
            } else {
                ret = Constants.INVOKE_STATUS_EXEC;
            }
            throw e;
        } finally {
            if (isNormal) {
                long now = System.currentTimeMillis();
                aliveStat.onCallFinished(ret, config, now);
                boolean alive = aliveStat.isAlive();
                if (!isDestroyed() && isAvailable() != alive) {
                    setAvailable(alive);
                }
                if (recordStat && ret >= Constants.INVOKE_STATUS_SUCC && ret <= Constants.INVOKE_STATUS_TIMEOUT) {
                    getCachedStatBody(inv.getMethodName(), ret).onCallFinished(now - begin, ret);
                }
            }
        }
    }

    private boolean isStatEnabled() {
        String stat = config.getStat();
        return stat != null && !stat.isEmpty();
    }

    private TarsMethodInfo getMethodInfo(Method method) {
        Map<Method, TarsMethodInfo> map = this.methodInfoMap;
        if (map == null) {
            map = AnalystManager.getInstance().getMethodMap(super.getApi());
        }
        return map != null ? map.get(method) : null;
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
        return clients.length == 1 ? clients[0] : clients[(index.getAndIncrement() & Integer.MAX_VALUE) % clients.length];
    }

    private CompletableFuture<Response> sendRequest(RPCClient client, TarsServantRequest request, Request.InvokeStatus invokeStatus) throws Throwable {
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

    private TarsServantResponse awaitSyncResponse(TarsServantRequest request, CompletableFuture<Response> future, int timeoutMs) throws Throwable {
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

    private void invokePing(Map<String, String> context) throws Throwable {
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
        CompletableFuture<Response> responseCompletableFuture = sendRequest(client, request, Request.InvokeStatus.SYNC_CALL);
        TarsServantResponse response = awaitSyncResponse(request, responseCompletableFuture, timeoutMs);
        if (response.getRet() != TarsHelper.SERVERSUCCESS) {
            throw ServerException.makeException(response.getRet(), response.getRemark());
        }
    }

    private TarsServantResponse invokeWithSync(String funcName, TarsMethodInfo methodInfo, Object args[], Map<String, String> context) throws Throwable {
        RPCClient client = getClient();
        TarsServantRequest request = new TarsServantRequest();
        request.setVersion(TarsHelper.VERSION);
        request.setMessageType(isHashInvoke(context) ? TarsHelper.MESSAGETYPEHASH : TarsHelper.MESSAGETYPENULL);
        request.setPacketType(TarsHelper.NORMAL);
        request.setServantName(objName);
        request.setFunctionName(funcName);
        request.setApi(super.getApi());
        request.setMethodInfo(methodInfo);
        request.setMethodParameters(args);
        request.setContext(context);
        int timeoutMs = config.getSyncTimeout() > 0 ? config.getSyncTimeout() : Constants.DEFAULT_SYNC_TIME;
        request.setTimeout(timeoutMs);
        request.setInvokeStatus(Request.InvokeStatus.SYNC_CALL);
        applyDyeing(request);
        CompletableFuture<Response> responseCompletableFuture = sendRequest(client, request, Request.InvokeStatus.SYNC_CALL);
        return awaitSyncResponse(request, responseCompletableFuture, timeoutMs);
    }

    private void invokeWithAsync(String realFuncName, TarsMethodInfo methodInfo, Object[] args, Map<String, String> context) throws Throwable {
        final RPCClient client = getClient();
        final Object callbackObj = (args != null && args.length > 0) ? args[0] : null;
        final TarsServantRequest request = new TarsServantRequest();
        request.setVersion(TarsHelper.VERSION);
        request.setMessageType(isHashInvoke(context) ? TarsHelper.MESSAGETYPEHASH : TarsHelper.MESSAGETYPENULL);
        request.setPacketType(callbackObj == null ? TarsHelper.ONEWAY : TarsHelper.NORMAL);
        request.setServantName(objName);
        request.setFunctionName(realFuncName);
        request.setApi(super.getApi());
        request.setMethodInfo(methodInfo);
        request.setMethodParameters(args);
        request.setContext(context);
        int timeoutMs = config.getAsyncTimeout() > 0 ? config.getAsyncTimeout() : Constants.DEFAULT_ASYNC_TIME;
        request.setTimeout(timeoutMs);
        request.setInvokeStatus(Request.InvokeStatus.ASYNC_CALL);
        applyDyeing(request);

        if (callbackObj == null) {
            client.sendOneWay(request);
            return;
        }

        final int requestId = request.getRequestId();
        final CompletableFuture<Response> future = sendRequest(client, request, Request.InvokeStatus.ASYNC_CALL);
        final AtomicBoolean callbackInvoked = new AtomicBoolean(false);
        final Timeout timeoutTask = future.isDone() ? null : ASYNC_TIMEOUT_TIMER.newTimeout(timeout -> {
            if (callbackInvoked.compareAndSet(false, true)) {
                TicketFeature removed = TicketFeature.removeFeature(requestId);
                if (removed != null) {
                    removed.cancel(false);
                }
                invokeCallbackExpired(callbackObj);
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
                invokeCallbackException(callbackObj, cause);
                return;
            }
            try {
                TarsServantResponse tarsResp = (TarsServantResponse) resp;
                if (tarsResp == null) {
                    invokeCallbackException(callbackObj, new TarsException("null response"));
                    return;
                }
                if (tarsResp.getRet() != TarsHelper.SERVERSUCCESS) {
                    invokeCallbackException(callbackObj, ServerException.makeException(tarsResp.getRet(), tarsResp.getRemark()));
                    return;
                }
                if (tarsResp.getCause() != null) {
                    invokeCallbackException(callbackObj, tarsResp.getCause());
                    return;
                }
                invokeCallbackSuccess(callbackObj, realFuncName, tarsResp);
            } catch (Throwable t) {
                invokeCallbackException(callbackObj, t);
            }
        });
    }

    private void invokeCallbackSuccess(Object callbackObj, String realFuncName, TarsServantResponse tarsResp) throws Exception {
        SyncCallbackMeta meta = syncCallbackMetaMap.get(realFuncName);
        Object[] cbArgs;
        String cbMethodName;
        String cbCacheKey;
        int argCount;
        if (meta != null) {
            argCount = meta.argCount;
            cbMethodName = meta.cbMethodName;
            cbCacheKey = meta.cbCacheKey;
            if (argCount == 0) {
                cbArgs = EMPTY_OBJECT_ARRAY;
            } else {
                byte[] data = tarsResp.getData() != null ? tarsResp.getData() : EMPTY_BYTES;
                TarsInputStream jis = new TarsInputStream(data);
                Charset charset = tarsResp.getCharsetName() != null ? tarsResp.getCharsetName() : Constants.DEFAULT_CHARSET;
                jis.setServerEncoding(charset);
                cbArgs = new Object[argCount];
                int idx = 0;
                if (meta.returnInfo != null) {
                    cbArgs[idx++] = jis.read(meta.returnInfo.getStamp(), meta.returnInfo.getOrder(), true);
                }
                for (TarsMethodParameterInfo info : meta.holderParams) {
                    cbArgs[idx++] = jis.read(info.getStamp(), info.getOrder(), true);
                }
            }
        } else {
            argCount = 0;
            cbArgs = EMPTY_OBJECT_ARRAY;
            cbMethodName = "callback_" + realFuncName;
            cbCacheKey = cbMethodName + "#0";
        }
        Method target = resolveCallbackMethod(callbackObj.getClass(), cbMethodName, cbCacheKey, argCount);
        target.invoke(callbackObj, cbArgs);
    }

    private static Method resolveCallbackMethod(Class<?> cbClass, String cbMethodName, String cbCacheKey, int argCount)
            throws NoSuchMethodException {
        ConcurrentHashMap<String, Method> classCache = CALLBACK_METHOD_CACHE.get(cbClass);
        Method target = classCache.get(cbCacheKey);
        if (target != null) {
            return target;
        }
        for (Method m : cbClass.getMethods()) {
            if (m.getName().equals(cbMethodName) && m.getParameterCount() == argCount) {
                target = m;
                break;
            }
        }
        if (target == null) {
            for (Method m : cbClass.getDeclaredMethods()) {
                if (m.getName().equals(cbMethodName) && m.getParameterCount() == argCount) {
                    target = m;
                    break;
                }
            }
        }
        if (target == null) {
            throw new NoSuchMethodException("Callback method not found: " + cbMethodName + " with " + argCount + " args");
        }
        target.setAccessible(true);
        Method existing = classCache.putIfAbsent(cbCacheKey, target);
        return existing != null ? existing : target;
    }

    private void invokeCallbackException(Object callbackObj, Throwable cause) {
        if (callbackObj instanceof TarsAbstractCallback) {
            ((TarsAbstractCallback) callbackObj).callback_exception(cause);
        }
    }

    private void invokeCallbackExpired(Object callbackObj) {
        if (callbackObj instanceof TarsAbstractCallback) {
            ((TarsAbstractCallback) callbackObj).callback_expired();
        }
    }

    /**
     * promise call
     */
    @SuppressWarnings("unchecked")
    private <V> CompletableFuture<V> invokeWithPromiseFuture(String realFuncName, TarsMethodInfo methodInfo, Object args[], Map<String, String> context) throws Throwable {
        final RPCClient client = getClient();
        final TarsServantRequest request = new TarsServantRequest();
        request.setVersion(TarsHelper.VERSION);
        request.setMessageType(isHashInvoke(context) ? TarsHelper.MESSAGETYPEHASH : TarsHelper.MESSAGETYPENULL);
        request.setPacketType(TarsHelper.NORMAL);
        request.setServantName(objName);
        request.setFunctionName(realFuncName);
        request.setContext(context);
        request.setMethodParameters(args);
        request.setInvokeStatus(Request.InvokeStatus.FUTURE_CALL);
        request.setApi(super.getApi());
        request.setMethodInfo(methodInfo);
        int timeoutMs = config.getAsyncTimeout() > 0 ? config.getAsyncTimeout() : Constants.DEFAULT_ASYNC_TIME;
        request.setTimeout(timeoutMs);
        applyDyeing(request);

        final int requestId = request.getRequestId();
        CompletableFuture<Response> tarsResponse = sendRequest(client, request, Request.InvokeStatus.FUTURE_CALL);
        CompletableFuture<V> resultFuture = new CompletableFuture<>();
        final Timeout timeoutTask = tarsResponse.isDone() ? null : ASYNC_TIMEOUT_TIMER.newTimeout(timeout -> {
            if (resultFuture.completeExceptionally(new TimeoutException(objName + "." + realFuncName + " timed out after " + timeoutMs + "ms"))) {
                TicketFeature removed = TicketFeature.removeFeature(requestId);
                if (removed != null) {
                    removed.cancel(false);
                }
            }
        }, timeoutMs, TimeUnit.MILLISECONDS);
        tarsResponse.whenComplete((tarsresponseObj, err) -> {
            if (timeoutTask != null) {
                timeoutTask.cancel();
            }
            if (err != null) {
                Throwable cause = (err instanceof CompletionException && err.getCause() != null) ? err.getCause() : err;
                resultFuture.completeExceptionally(cause);
                return;
            }
            TarsServantResponse tarsServantResponse = (TarsServantResponse) tarsresponseObj;
            if (tarsServantResponse == null) {
                resultFuture.completeExceptionally(new TarsException("null response"));
            } else if (tarsServantResponse.getRet() != TarsHelper.SERVERSUCCESS) {
                resultFuture.completeExceptionally(ServerException.makeException(tarsServantResponse.getRet(), tarsServantResponse.getRemark()));
            } else if (tarsServantResponse.getCause() != null) {
                resultFuture.completeExceptionally(tarsServantResponse.getCause());
            } else {
                resultFuture.complete((V) tarsServantResponse.getResult());
            }
        });
        return resultFuture;
    }

    private boolean isHashInvoke(Map<String, String> context) {
        return context != null && !context.isEmpty() && context.containsKey(Constants.TARS_HASH);
    }
}
