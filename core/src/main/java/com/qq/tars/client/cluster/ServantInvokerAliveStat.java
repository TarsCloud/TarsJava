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

package com.qq.tars.client.cluster;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.common.util.Constants;
import com.qq.tars.support.log.LoggerFactory;

import java.util.logging.Level;
import java.util.logging.Logger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

public class ServantInvokerAliveStat {
    private static final Logger logger = LoggerFactory.getClientLogger();

    private final String identity;
    private final AtomicBoolean lastCallSuccess = new AtomicBoolean(true);
    private final LongAdder successCount = new LongAdder();
    private volatile long timeout_startTime = 0;
    private long frequencyFailInvoke = 0;
    private long frequencyFailInvoke_startTime = 0;
    private long timeoutCount = 0;
    private long failedCount = 0;
    private boolean netConnectTimeout = false;
    private volatile boolean alive = true;
    private volatile long lastRetryTime = 0;
    private volatile boolean cleanSuccessState = false;

    ServantInvokerAliveStat(String identity) {
        this.identity = identity;
    }

    public boolean isAlive() {
        return alive;
    }

    public void onCallFinished(int ret, ServantProxyConfig config) {
        onCallFinished(ret, config, System.currentTimeMillis());
    }

    public void onCallFinished(int ret, ServantProxyConfig config, long now) {
        if (ret == Constants.INVOKE_STATUS_SUCC && cleanSuccessState) {
            long start = timeout_startTime;
            if (now <= start + config.getCheckInterval()) {
                successCount.increment();
                return;
            }
        }
        onCallFinishedSlow(ret, config, now);
    }

    private synchronized void onCallFinishedSlow(int ret, ServantProxyConfig config, long now) {
        if (ret == Constants.INVOKE_STATUS_SUCC) {
            frequencyFailInvoke = 0;
            frequencyFailInvoke_startTime = 0;
            if (!lastCallSuccess.get()) {
                lastCallSuccess.set(true);
            }
            netConnectTimeout = false;
            successCount.increment();
        } else {
            cleanSuccessState = false;
            if (ret == Constants.INVOKE_STATUS_TIMEOUT) {
                if (!lastCallSuccess.get()) {
                    frequencyFailInvoke++;
                } else {
                    lastCallSuccess.set(false);
                    frequencyFailInvoke = 1;
                    frequencyFailInvoke_startTime = now;
                }
                netConnectTimeout = false;
                timeoutCount++;
            } else if (ret == Constants.INVOKE_STATUS_EXEC) {
                if (!lastCallSuccess.get()) {
                    frequencyFailInvoke++;
                } else {
                    lastCallSuccess.set(false);
                    frequencyFailInvoke = 1;
                    frequencyFailInvoke_startTime = now;
                }
                netConnectTimeout = false;
                failedCount++;
            } else if (ret == Constants.INVOKE_STATUS_NETCONNECTTIMEOUT) {
                netConnectTimeout = true;
            }
        }

        if ((timeout_startTime + config.getCheckInterval()) < now) {
            timeoutCount = 0;
            failedCount = 0;
            successCount.reset();
            timeout_startTime = now;
        }

        if (alive) {
            if (timeoutCount >= config.getMinTimeoutInvoke()) {
                long totalCount = timeoutCount + failedCount + successCount.sum();
                double radio = totalCount > 0 ? div(timeoutCount, totalCount, 2) : 0.0;
                if (radio > config.getFrequenceFailRadio()) {
                    alive = false;
                    cleanSuccessState = false;
                    lastRetryTime = now;
                    logger.info(identity + "|alive=false|radio=" + radio + "|" + toString());
                }
            }

            if (alive) {
                if (frequencyFailInvoke >= config.getFrequenceFailInvoke() && (frequencyFailInvoke_startTime + 5000) > now) {
                    alive = false;
                    cleanSuccessState = false;
                    lastRetryTime = now;
                    logger.log(Level.INFO, "{0}|alive=false|frequenceFailInvoke={1}|{2}", new Object[]{identity, frequencyFailInvoke, toString()});
                }
            }

            if (alive) {
                if (netConnectTimeout) {
                    alive = false;
                    cleanSuccessState = false;
                    lastRetryTime = now;
                    logger.log(Level.INFO, "{0}|alive=false|netConnectTimeout|{1}", new Object[]{identity, toString()});
                }
            }
        } else {
            if (ret == Constants.INVOKE_STATUS_SUCC) {
                alive = true;
            }
        }

        if (ret == Constants.INVOKE_STATUS_SUCC
                && alive
                && timeoutCount == 0
                && failedCount == 0
                && frequencyFailInvoke == 0
                && !netConnectTimeout
                && timeout_startTime > 0) {
            cleanSuccessState = true;
        }
    }

    public long getLastRetryTime() {
        return lastRetryTime;
    }

    public void setLastRetryTime(long lastRetryTime) {
        this.lastRetryTime = lastRetryTime;
    }

    public String toString() {
        StringBuilder build = new StringBuilder();
        build.append("lastCallSucc:").append(lastCallSuccess.get()).append("|");
        build.append("timeoutCount:").append(timeoutCount).append("|");
        build.append("failedCount:").append(failedCount).append("|");
        build.append("succCount:").append(successCount.sum()).append("|");
        build.append("available:").append(alive).append("|");
        build.append("netConnectTimeout:").append(netConnectTimeout).append("|");

        build.append("timeout_startTime:").append(new Date(timeout_startTime)).append("|");
        build.append("frequenceFailInvoke:").append(frequencyFailInvoke).append("|");
        build.append("frequenceFailInvoke_startTime:").append(new Date(frequencyFailInvoke_startTime)).append("|");
        build.append("lastRetryTime:").append(new Date(lastRetryTime));
        return build.toString();
    }

    private double div(double v1, double v2, int scale) {
        if (scale < 0) {
            throw new IllegalArgumentException("The scale must be a positive integer or zero");
        }
        BigDecimal b1 = new BigDecimal(Double.toString(v1));
        BigDecimal b2 = new BigDecimal(Double.toString(v2));
        return b1.divide(b2, scale, RoundingMode.HALF_UP).doubleValue();
    }
}
