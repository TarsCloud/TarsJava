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
package com.qq.tars.example.native_server;

import com.qq.tars.common.support.Holder;
import com.qq.tars.example.nativedemo.DemoItem;
import com.qq.tars.example.nativedemo.DemoRequest;
import com.qq.tars.example.nativedemo.DemoResponse;
import com.qq.tars.example.nativedemo.DemoServant;
import com.qq.tars.example.nativedemo.Status;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Zero-reflection servant implementation for {@link DemoServant}.
 */
public final class DemoServantImpl implements DemoServant {

    private final AtomicInteger notifyCounter = new AtomicInteger(0);

    @Override
    public String hello(int id, String name, boolean flag, double ratio) {
        return String.format(Locale.ROOT, "hello#%d:%s:flag=%s:ratio=%.3f", id, name, flag, ratio);
    }

    @Override
    public DemoResponse echoStruct(DemoRequest req) {
        DemoResponse rsp = new DemoResponse();
        rsp.code = 0;
        rsp.message = "echo:" + (req != null ? req.requestId : "null");
        rsp.status = req != null ? req.status : Status.STATUS_FAILED.value();
        rsp.echoedPayload = (req != null && req.payload != null) ? req.payload.clone() : new byte[0];
        rsp.echoedRequest = req;
        return rsp;
    }

    @Override
    public int computeWithOut(
            int a,
            long b,
            String tag,
            Holder<Long> sum,
            Holder<String> summary,
            Holder<DemoItem> item,
            Holder<byte[]> digest) {
        long total = (long) a + b;
        sum.setValue(total);
        summary.setValue(tag + "=" + total);

        byte[] raw = new byte[]{0x00, 0x01, 0x7f, (byte) 0x80, (byte) 0xff};
        DemoItem outItem = new DemoItem(a, "out:" + tag, raw, Status.STATUS_OK.value());
        item.setValue(outItem);

        digest.setValue(new byte[]{
                (byte) (a & 0xff),
                (byte) ((total >>> 16) & 0xff),
                (byte) ((total >>> 8) & 0xff),
                (byte) (total & 0xff)
        });
        return a;
    }

    @Override
    public void notifyOnly(int seq, String note) {
        notifyCounter.incrementAndGet();
    }

    @Override
    public int getNotifyCount() {
        return notifyCounter.get();
    }

    @Override
    public String routedEcho(String routeKey, String payload) {
        return "routed[" + routeKey + "]:" + payload;
    }
}
