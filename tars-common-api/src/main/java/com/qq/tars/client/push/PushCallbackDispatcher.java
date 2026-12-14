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
package com.qq.tars.client.push;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Asynchronous dispatcher for {@link PushCallback} invocations so slow user callbacks
 * never stall Netty IO event-loop threads.
 */
public final class PushCallbackDispatcher {
    private static final Logger logger = Logger.getLogger(PushCallbackDispatcher.class.getName());

    private static final class ExecutorHolder {
        static final ExecutorService INSTANCE = Executors.newVirtualThreadPerTaskExecutor();
    }

    private PushCallbackDispatcher() {
    }

    private static ExecutorService executor() {
        return ExecutorHolder.INSTANCE;
    }

    /**
     * Dispatch a push payload asynchronously to {@code callback}.
     */
    public static void dispatch(PushCallback callback, byte[] payload) {
        if (callback == null) {
            return;
        }
        byte[] data = payload != null ? payload : new byte[0];
        executor().execute(() -> {
            try {
                callback.onPush(data);
            } catch (Throwable t) {
                logger.log(Level.WARNING, "[tars] PushCallback threw uncaught exception", t);
            }
        });
    }

    /**
     * Dispatch a connection-close notification asynchronously to {@code callback}.
     */
    public static void dispatchClose(PushCallback callback, String remoteAddress) {
        if (callback == null) {
            return;
        }
        String addr = remoteAddress != null ? remoteAddress : "";
        executor().execute(() -> {
            try {
                callback.onClose(addr);
            } catch (Throwable t) {
                logger.log(Level.WARNING, "[tars] PushCallback.onClose threw uncaught exception", t);
            }
        });
    }

    /**
     * Dispatch a server {@code _reconnect_} notification asynchronously to {@code callback}.
     */
    public static void dispatchReconnect(PushCallback callback) {
        if (callback == null) {
            return;
        }
        executor().execute(() -> {
            try {
                callback.onReconnect();
            } catch (Throwable t) {
                logger.log(Level.WARNING, "[tars] PushCallback.onReconnect threw uncaught exception", t);
            }
        });
    }

    /**
     * Dispatch an arbitrary async task off the IO event loop (e.g., server push handlers).
     */
    public static void execute(Runnable task) {
        if (task == null) {
            return;
        }
        executor().execute(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                logger.log(Level.WARNING, "[tars] Async push task threw uncaught exception", t);
            }
        });
    }
}
