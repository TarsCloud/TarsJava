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

package com.qq.tars.server.core;

import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;
import com.qq.tars.common.Filter;
import com.qq.tars.common.FilterChain;
import com.qq.tars.common.FilterKind;
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.DyeingKeyCache;
import com.qq.tars.common.util.DyeingSwitch;
import com.qq.tars.context.TarsContext;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.exc.ServerDecodeException;
import com.qq.tars.rpc.exc.ServerException;
import com.qq.tars.rpc.exc.ServerNoFuncException;
import com.qq.tars.rpc.exc.ServerNoServantException;
import com.qq.tars.rpc.exc.ServerQueueTimeoutException;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatcherRegistry;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.support.om.OmServiceMngr;
import com.qq.tars.support.stat.InvokeStatHelper;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.logging.Logger;

public class TarsServantProcessor implements Processor {
    private static final Logger logger = Logger.getLogger(TarsServantProcessor.class.getName());

    private static final String FLOW_SEP_FLAG = "|";
    private static final Logger flowLogger = Logger.getLogger("tarsserver");
    private static final ConcurrentHashMap<String, Charset> CHARSET_CACHE = new ConcurrentHashMap<>(4);
    private static final AttributeKey<String> REMOTE_ADDR_ATTR = AttributeKey.valueOf(TarsServantProcessor.class, "REMOTE_ADDR");
    private static final AttributeKey<String> REMOTE_HOST_ATTR = AttributeKey.valueOf(TarsServantProcessor.class, "REMOTE_HOST");

    public static void printServiceFlowLog(Logger logger, TarsServantRequest request, int status, long cost,
                                           String remark) {
        if (status == TarsHelper.SERVERSUCCESS && !isFlowLogEnable()) {
            return;
        }
        if (!logger.isLoggable(Level.INFO)) {
            return;
        }
        printServiceFlowLogDirect(logger, request, status, cost, remark);
    }

    private static void printServiceFlowLogDirect(Logger logger, TarsServantRequest request, int status, long cost,
                                                  String remark) {
        StringBuilder sb = new StringBuilder(128);
        sb.append(FLOW_SEP_FLAG);
        sb.append(request.getServantName()).append(FLOW_SEP_FLAG);
        sb.append(request.getFunctionName()).append(FLOW_SEP_FLAG);
        sb.append(status).append(FLOW_SEP_FLAG).append(cost);
        sb.append(FLOW_SEP_FLAG).append(remark);
        logger.info(sb.toString());
    }

    public static boolean isFlowLogEnable() {
        ServerConfig serverConfig = ConfigurationManager.getInstance().getServerConfig();
        if (serverConfig == null) {
            return false;
        }
        int logRate = serverConfig.getLogRate();
        if (logRate <= 0) {
            return false;
        }
        if (logRate >= 100) {
            return true;
        }
        return ThreadLocalRandom.current().nextInt(100) < logRate;
    }

    private static Charset resolveCharset(String charsetName) {
        if (charsetName == null || "UTF-8".equals(charsetName) || "utf-8".equals(charsetName)) {
            return StandardCharsets.UTF_8;
        }
        Charset cached = CHARSET_CACHE.get(charsetName);
        if (cached != null) {
            return cached;
        }
        Charset cs = Charset.forName(charsetName);
        CHARSET_CACHE.putIfAbsent(charsetName, cs);
        return cs;
    }

    private static String getRemoteAddressString(Channel clientChannel) {
        if (clientChannel == null) {
            return null;
        }
        Attribute<String> attr = clientChannel.attr(REMOTE_ADDR_ATTR);
        String addr = attr.get();
        if (addr == null) {
            SocketAddress remoteAddress = clientChannel.remoteAddress();
            if (remoteAddress != null) {
                addr = remoteAddress.toString();
                attr.set(addr);
            }
        }
        return addr;
    }

    private static String getRemoteHostString(Channel clientChannel) {
        if (clientChannel == null) {
            return "0.0.0.0";
        }
        Attribute<String> attr = clientChannel.attr(REMOTE_HOST_ATTR);
        String host = attr.get();
        if (host == null) {
            SocketAddress remoteAddress = clientChannel.remoteAddress();
            if (remoteAddress instanceof InetSocketAddress) {
                host = ((InetSocketAddress) remoteAddress).getHostString();
            }
            if (host == null) {
                host = "0.0.0.0";
            }
            attr.set(host);
        }
        return host;
    }

    static void dispatchToSkeleton(ServantHomeSkeleton skeleton, TarsServantRequest request, TarsServantResponse response)
            throws Throwable {
        dispatchInternal(skeleton, skeleton.getDispatcher(), request, response);
    }

    private static void dispatchInternal(ServantHomeSkeleton skeleton, TarsServantDispatcher<?> dispatcher,
                                         TarsServantRequest request, TarsServantResponse response) throws Throwable {
        Charset charset = response.getCharsetName() != null ? response.getCharsetName() : Constants.DEFAULT_CHARSET;
        ByteBuf bodyBuf = request.getBodyBuffer();
        TarsInputStream bodyIn;
        if (bodyBuf != null && bodyBuf.isReadable()) {
            bodyIn = TarsInputStream.fromSlice(bodyBuf);
        } else if (request.getData() != null && request.getData().length > 0) {
            bodyIn = new TarsInputStream(request.getData());
        } else {
            bodyIn = TarsInputStream.fromSlice(Unpooled.EMPTY_BUFFER);
        }
        NamedArguments named = null;
        if (request.getVersion() != TarsHelper.VERSION) {
            named = NamedArguments.forRequest(dispatcher.apiClass(), request, charset);
            bodyIn = named.decode(bodyIn.toByteArray());
            Context<?, ?> context = ContextManager.getContext();
            if (context != null) context.setAttribute(NamedArguments.class.getName(), named);
        }
        bodyIn.setServerEncoding(charset);

        TarsBodyWriter writer = skeleton != null
                ? skeleton.dispatch(request, bodyIn, response, charset)
                : dispatcher.dispatch(request, bodyIn, response, charset);
        if (writer == TarsServantDispatcher.NO_FUNC) {
            throw new ServerNoFuncException(TarsHelper.SERVERNOFUNCERR,
                    "no func[" + request.getFunctionName() + "] on servant[" + request.getServantName() + "]");
        }
        if (!response.isAsyncMode()) {
            if (named == null) {
                response.setBodyWriter(writer);
            } else {
                response.setData(named.encode(writer));
            }
        }
    }

    @Override
    public Response process(Request req, Channel clientChannel) {
        TarsServantRequest request = (TarsServantRequest) req;
        TarsServantResponse response = createResponse(request, clientChannel);
        try {
            if (TarsHelper.isPing(request.getFunctionName())) {
                if (flowLogger.isLoggable(Level.INFO)) {
                    int ret = response.getRet();
                    if (ret != TarsHelper.SERVERSUCCESS || isFlowLogEnable()) {
                        printServiceFlowLogDirect(flowLogger, request, ret,
                                System.currentTimeMillis() - req.getBornTime(), "");
                    }
                }
                reportServerStat(clientChannel, request, response, req.getBornTime());
                return response;
            }

            long startTime = req.getBornTime();
            int waitingTime = -1;
            String remark = "";
            Thread currentThread = null;
            ClassLoader oldClassLoader = null;
            boolean contextRegistered = false;
            boolean enteredDispatch = false;
            try {
                if (response.getRet() != TarsHelper.SERVERSUCCESS) {
                    throw new ServerDecodeException(response.getRet(), "decode error.");
                }

                waitingTime = (int) (startTime - req.getBornTime());
                if (waitingTime > 0 || logger.isLoggable(Level.FINE)) {
                    ServerConfig cfg = ConfigurationManager.getInstance().getServerConfig();
                    ServantAdapterConfig adapterConf = (cfg != null && cfg.getServantAdapterConfMap() != null)
                            ? cfg.getServantAdapterConfMap().get(request.getServantName())
                            : null;
                    int maxWaitingTimeInQueue = adapterConf != null ? adapterConf.getQueueTimeout() : 60000;
                    if (logger.isLoggable(Level.FINE)) {
                        logger.log(Level.FINE, "waittime:queu_time{0},{1},{2},{3}",
                                new Object[]{waitingTime, maxWaitingTimeInQueue, startTime, req.getBornTime()});
                    }
                    if (waitingTime > maxWaitingTimeInQueue) {
                        throw new ServerQueueTimeoutException(TarsHelper.SERVERQUEUETIMEOUT, "queue timeout.");
                    }
                }

                String servantName = request.getServantName();
                String functionName = request.getFunctionName();

                Context<?, ?> context = ContextManager.registerContext(request, response);
                context.initInternal(startTime, getRemoteAddressString(clientChannel), servantName, functionName, clientChannel);
                TarsContext tarsContext = TarsContext.current();
                tarsContext.set(TarsContext.REQUEST, request);
                tarsContext.set(TarsContext.RESPONSE, response);
                tarsContext.set(TarsContext.SERVANT_NAME, servantName);
                tarsContext.set(TarsContext.CHANNEL, clientChannel);
                contextRegistered = true;

                AppContext appContext = AppContextManager.getInstance().getAppContext();
                ServantHomeSkeleton skeleton = appContext != null ? appContext.getCapHomeSkeleton(servantName) : null;
                TarsServantDispatcher<?> dispatcher = skeleton != null
                        ? skeleton.getDispatcher()
                        : TarsDispatcherRegistry.getInstance().get(servantName);
                if (dispatcher == null) {
                    throw new ServerNoServantException(TarsHelper.SERVERNOSERVANTERR, "empty servantImp.");
                }

                currentThread = Thread.currentThread();
                oldClassLoader = currentThread.getContextClassLoader();

                preInvokeSkeleton();
                List<Filter> filters = appContext != null ? appContext.getFilters(FilterKind.SERVER) : null;
                enteredDispatch = true;
                if (filters == null || filters.isEmpty() || skeleton == null) {
                    dispatchInternal(skeleton, dispatcher, request, response);
                } else {
                    FilterChain filterChain = new TarsServerFilterChain(filters, servantName, FilterKind.SERVER, skeleton);
                    filterChain.doFilter(request, response);
                }
            } catch (Throwable cause) {
                if (logger.isLoggable(Level.FINE)) {
                    logger.log(Level.FINE, "[tars] server process error", cause);
                }
                int errCode;
                if (cause instanceof ServerException) {
                    errCode = ((ServerException) cause).getRet();
                } else if (cause instanceof TarsDecodeException) {
                    errCode = TarsHelper.SERVERDECODEERR;
                } else if (enteredDispatch) {
                    errCode = TarsHelper.SERVERUNCATCHEDERR;
                } else if (cause instanceof IllegalArgumentException) {
                    errCode = TarsHelper.SERVERDECODEERR;
                } else {
                    errCode = TarsHelper.SERVERUNKNOWNERR;
                }

                if (response.isAsyncMode()) {
                    try {
                        Context<TarsServantRequest, TarsServantResponse> context = ContextManager.getContext();
                        AsyncContext aContext = context.getAttribute(AsyncContext.PORTAL_CAP_ASYNC_CONTEXT_ATTRIBUTE);
                        if (aContext != null) {
                            aContext.writeException(cause);
                        }
                    } catch (Exception ex) {
                        logger.log(Level.WARNING, "[tars] async writeException error", ex);
                    }
                } else {
                    response.setResult(null);
                    response.setBodyWriter(null);
                    response.setCause(cause);
                    response.setRet(errCode);
                    remark = cause.getMessage() != null ? cause.getMessage() : cause.toString();
                    response.setRemark(remark);
                }
            } finally {
                request.setRouteKeyCallback(null);
                if (oldClassLoader != null && currentThread.getContextClassLoader() != oldClassLoader) {
                    currentThread.setContextClassLoader(oldClassLoader);
                }
                if (contextRegistered) {
                    ContextManager.releaseContext();
                }
                if (!response.isAsyncMode() && flowLogger.isLoggable(Level.INFO)) {
                    int ret = response.getRet();
                    if (ret != TarsHelper.SERVERSUCCESS || isFlowLogEnable()) {
                        printServiceFlowLogDirect(flowLogger, request, ret, System.currentTimeMillis() - startTime, remark);
                    }
                }
                if (contextRegistered) {
                    postInvokeSkeleton();
                }
                if (waitingTime > 0) {
                    OmServiceMngr.getInstance().reportWaitingTimeProperty(waitingTime);
                }
                reportServerStat(clientChannel, request, response, startTime);
            }
            return response;
        } finally {
            request.releaseBody();
        }
    }

    @Override
    public void overload(Request req, Channel session) {
        TarsServantRequest request = (TarsServantRequest) req;
        try {
            TarsServantResponse response = createResponse(request, session);
            if (!TarsHelper.isPing(request.getFunctionName())) {
                if (response.getRet() == TarsHelper.SERVERSUCCESS) {
                    response.setRet(TarsHelper.SERVEROVERLOAD);
                }
            }
            session.writeAndFlush(response);
        } catch (Throwable ex) {
            logger.log(Level.WARNING, "[tars] overload response write failed", ex);
        } finally {
            request.releaseBody();
        }
    }

    private void reportServerStat(Channel channel, TarsServantRequest request, TarsServantResponse response, long startTime) {
        if (request.getVersion() == TarsHelper.VERSION2 || request.getVersion() == TarsHelper.VERSION3) {
            reportServerStat(channel, Constants.TARS_TUP_CLIENT, request, response, startTime);
        } else if (request.getMessageType() == TarsHelper.ONEWAY) {
            reportServerStat(channel, Constants.TARS_ONE_WAY_CLIENT, request, response, startTime);
        }
    }

    private void reportServerStat(Channel channel, String moduleName, TarsServantRequest request, TarsServantResponse response,
                                  long startTime) {
        ServerConfig serverConfig = ConfigurationManager.getInstance().getServerConfig();
        if (serverConfig == null) {
            return;
        }
        ServantAdapterConfig servantAdapterConfig = serverConfig.getServantAdapterConfMap().get(request.getServantName());
        if (servantAdapterConfig == null) {
            return;
        }
        CommunicatorConfig communicatorConfig = serverConfig.getCommunicatorConfig();
        if (communicatorConfig == null) {
            return;
        }
        Endpoint serverEndpoint = servantAdapterConfig.getEndpoint();
        String masterIp = getRemoteHostString(channel);
        int result = response.getRet() == TarsHelper.SERVERSUCCESS ? Constants.INVOKE_STATUS_SUCC : Constants.INVOKE_STATUS_EXEC;
        InvokeStatHelper.getInstance().addProxyStat(request.getServantName()).addInvokeTimeByServer(
                moduleName, serverConfig.getApplication(), serverConfig.getServerName(),
                communicatorConfig.getSetName(), communicatorConfig.getSetArea(), communicatorConfig.getSetID(),
                request.getFunctionName(), masterIp, serverEndpoint.host(), serverEndpoint.port(),
                result, (System.currentTimeMillis() - startTime));
    }

    private TarsServantResponse createResponse(TarsServantRequest request, Channel channel) {
        TarsServantResponse response = new TarsServantResponse(request.getRequestId());
        response.setRet(request.getRet());
        response.setVersion(request.getVersion());
        response.setPacketType(request.getPacketType());
        response.setMessageType(request.getMessageType());
        response.setStatus(request.getStatus());
        response.setRequest(request);
        response.setCharsetName(resolveCharset(request.getCharsetName()));
        response.setTimeout(request.getTimeout());
        response.setContext(request.getContext());
        return response;
    }

    public void preInvokeSkeleton() {
        Request request = TarsContext.current().get(TarsContext.REQUEST);
        if (request instanceof TarsServantRequest) {
            initDyeing((TarsServantRequest) request);
        }
    }

    public void postInvokeSkeleton() {
        TarsContext.release();
    }

    private void initDyeing(TarsServantRequest request) {
        if ((request.getMessageType() & TarsHelper.MESSAGETYPEDYED) == TarsHelper.MESSAGETYPEDYED) {
            Map<String, String> status = request.getStatus();
            String routeKey = status != null ? status.get(DyeingSwitch.STATUS_DYED_KEY) : null;
            String fileName = status != null ? status.get(DyeingSwitch.STATUS_DYED_FILENAME) : null;
            DyeingSwitch.enableUnactiveDyeing(routeKey, fileName);
            return;
        }
        DyeingKeyCache dyeingKeyCache = DyeingKeyCache.getInstance();
        if (dyeingKeyCache.isEmpty()) {
            return;
        }
        String servantName = request.getServantName();
        String cacheRouteKey = dyeingKeyCache.get(servantName, request.getFunctionName());
        if (cacheRouteKey == null) {
            cacheRouteKey = dyeingKeyCache.get(servantName, "DyeingAllFunctionsFromInterface");
        }
        if (cacheRouteKey == null) {
            return;
        }
        final String expectedRouteKey = cacheRouteKey;
        request.setRouteKeyCallback(routeKeyValue -> {
            if (routeKeyValue != null && expectedRouteKey.equals(routeKeyValue.toString())) {
                ServerConfig cfg = ConfigurationManager.getInstance().getServerConfig();
                String fileName = cfg != null ? cfg.getServerName() : "";
                DyeingSwitch.enableUnactiveDyeing(expectedRouteKey, fileName);
            }
        });
    }
}
