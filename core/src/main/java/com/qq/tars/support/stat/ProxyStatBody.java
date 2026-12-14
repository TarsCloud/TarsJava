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

package com.qq.tars.support.stat;

import com.qq.tars.common.util.Constants;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BiConsumer;

public class ProxyStatBody {

    private final LongAdder count = new LongAdder();
    private final LongAdder execCount = new LongAdder();
    private final LongAdder timeoutCount = new LongAdder();

    private final LongAdder totalRspTime = new LongAdder();
    private final AtomicInteger maxRspTime = new AtomicInteger();
    private final AtomicInteger minRspTime = new AtomicInteger();

    public ConcurrentHashMap<Integer, AtomicInteger> intervalCount = new SyncingIntervalMap();

    ReentrantReadWriteLock intervListlock = new ReentrantReadWriteLock();
    CopyOnWriteArrayList<Integer> timeStatInterval = new CopyOnWriteArrayList<Integer>();

    private volatile IntervalSnapshot intervalSnapshot;

    private static final class IntervalSnapshot {
        final int[] thresholds;
        final LongAdder[] adders;
        final AtomicInteger[] atomicViews;

        IntervalSnapshot(int[] thresholds, LongAdder[] adders, AtomicInteger[] atomicViews) {
            this.thresholds = thresholds;
            this.adders = adders;
            this.atomicViews = atomicViews;
        }
    }

    private final class SyncingIntervalMap extends ConcurrentHashMap<Integer, AtomicInteger> {
        private static final long serialVersionUID = 1L;

        @Override
        public AtomicInteger get(Object key) {
            syncIntervalCounts();
            return super.get(key);
        }

        @Override
        public AtomicInteger getOrDefault(Object key, AtomicInteger defaultValue) {
            syncIntervalCounts();
            return super.getOrDefault(key, defaultValue);
        }

        @Override
        public Set<Entry<Integer, AtomicInteger>> entrySet() {
            syncIntervalCounts();
            return super.entrySet();
        }

        @Override
        public Collection<AtomicInteger> values() {
            syncIntervalCounts();
            return super.values();
        }

        @Override
        public void forEach(BiConsumer<? super Integer, ? super AtomicInteger> action) {
            syncIntervalCounts();
            super.forEach(action);
        }

        AtomicInteger rawComputeIfAbsent(Integer key) {
            return super.computeIfAbsent(key, k -> new AtomicInteger());
        }

        Set<Entry<Integer, AtomicInteger>> rawEntrySet() {
            return super.entrySet();
        }
    }

    public ProxyStatBody(List<Integer> interval) {
        setTimeStatInterval(interval);
    }

    public synchronized void setTimeStatInterval(List<Integer> interval) {
        List<Integer> copy = new ArrayList<Integer>(interval);
        timeStatInterval.clear();
        timeStatInterval.addAll(copy);

        IntervalSnapshot prev = this.intervalSnapshot;
        int size = copy.size();
        int[] thresholds = new int[size];
        LongAdder[] adders = new LongAdder[size];
        AtomicInteger[] views = new AtomicInteger[size];
        SyncingIntervalMap syncingMap = (intervalCount instanceof SyncingIntervalMap)
                ? (SyncingIntervalMap) intervalCount : null;

        for (int i = 0; i < size; i++) {
            Integer valObj = copy.get(i);
            int val = valObj.intValue();
            thresholds[i] = val;

            LongAdder existingAdder = findExistingAdder(prev, val);
            adders[i] = existingAdder != null ? existingAdder : new LongAdder();

            if (syncingMap != null) {
                views[i] = syncingMap.rawComputeIfAbsent(valObj);
            } else {
                views[i] = intervalCount.computeIfAbsent(valObj, k -> new AtomicInteger());
            }
        }
        this.intervalSnapshot = new IntervalSnapshot(thresholds, adders, views);
    }

    private static LongAdder findExistingAdder(IntervalSnapshot prev, int threshold) {
        if (prev == null) {
            return null;
        }
        int[] oldThresholds = prev.thresholds;
        for (int i = 0; i < oldThresholds.length; i++) {
            if (oldThresholds[i] == threshold) {
                return prev.adders[i];
            }
        }
        return null;
    }

    private void syncIntervalCounts() {
        IntervalSnapshot snap = this.intervalSnapshot;
        if (snap == null) {
            return;
        }
        LongAdder[] adders = snap.adders;
        AtomicInteger[] views = snap.atomicViews;
        for (int i = 0; i < adders.length; i++) {
            views[i].set((int) adders[i].sum());
        }
    }

    public void onCallFinished(long costTime, int callStatus) {
        if (callStatus == Constants.INVOKE_STATUS_SUCC) {
            count.increment();
            if (costTime > 0) {
                totalRspTime.add(costTime);
                int cost = (int) costTime;
                if (cost > maxRspTime.get()) {
                    updateMax(cost);
                } else if (cost < minRspTime.get()) {
                    updateMin(cost);
                }
            }
        } else if (callStatus == Constants.INVOKE_STATUS_EXEC) {
            execCount.increment();
        } else if (callStatus == Constants.INVOKE_STATUS_TIMEOUT) {
            timeoutCount.increment();
        }
        IntervalSnapshot snap = this.intervalSnapshot;
        if (snap != null) {
            int[] thresholds = snap.thresholds;
            for (int i = 0; i < thresholds.length; i++) {
                if (costTime <= thresholds[i]) {
                    snap.adders[i].increment();
                    break;
                }
            }
        }
    }

    private void updateMax(int cost) {
        int cur;
        while (cost > (cur = maxRspTime.get())) {
            if (maxRspTime.compareAndSet(cur, cost)) {
                return;
            }
        }
    }

    private void updateMin(int cost) {
        int cur;
        while (cost < (cur = minRspTime.get())) {
            if (minRspTime.compareAndSet(cur, cost)) {
                return;
            }
        }
    }

    public Object clone() {
        Object o = null;
        try {
            o = super.clone();
        } catch (CloneNotSupportedException ex) {
            assert false;
        }
        return o;
    }

    public void clear() {
        count.reset();
        execCount.reset();
        timeoutCount.reset();
        IntervalSnapshot snap = this.intervalSnapshot;
        if (snap != null) {
            for (LongAdder adder : snap.adders) {
                adder.reset();
            }
            for (AtomicInteger view : snap.atomicViews) {
                view.set(0);
            }
        }
        Set<Entry<Integer, AtomicInteger>> entries = (intervalCount instanceof SyncingIntervalMap)
                ? ((SyncingIntervalMap) intervalCount).rawEntrySet()
                : intervalCount.entrySet();
        for (Entry<Integer, AtomicInteger> entry : entries) {
            entry.getValue().set(0);
        }
        totalRspTime.reset();
        maxRspTime.set(0);
        minRspTime.set(0);
    }

    public int getCount() {
        return (int) count.sum();
    }

    public int getExecCount() {
        return (int) execCount.sum();
    }

    public int getTimeoutCount() {
        return (int) timeoutCount.sum();
    }

    public long getTotalRspTime() {
        return totalRspTime.sum();
    }

    public int getMaxRspTime() {
        return maxRspTime.get();
    }

    public int getMinRspTime() {
        return minRspTime.get();
    }
}
