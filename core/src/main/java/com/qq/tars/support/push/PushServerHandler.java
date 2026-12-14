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
package com.qq.tars.support.push;

/**
 * Server-side push lifecycle handler (aligned with TarsRust {@code PushServerHandler} and TarsGo {@code push.Handler}).
 */
public interface PushServerHandler {

    /**
     * Called when a client sends its initial connect/subscribe payload ({@code sFuncName = "push"}).
     * Use {@link PushContext#getConnId()} to target this client in subsequent {@link PushServer#send(long, byte[])} calls.
     *
     * @param ctx connection context
     * @param req raw request bytes from the client
     * @return raw response bytes sent back to the client
     */
    byte[] onConnect(PushContext ctx, byte[] req);

    /**
     * Called for subsequent non-ping requests on an already-connected push stream.
     * Defaults to delegating to {@link #onConnect(PushContext, byte[])}.
     *
     * @param ctx connection context
     * @param req raw request bytes from the client
     * @return raw response bytes sent back to the client
     */
    default byte[] onRequest(PushContext ctx, byte[] req) {
        return onConnect(ctx, req);
    }

    /**
     * Called when a client disconnects.
     *
     * @param ctx connection context
     */
    default void onClose(PushContext ctx) {
    }
}
