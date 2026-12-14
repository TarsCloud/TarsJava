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

package com.qq.tars.common.support;

import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.concurrent.TaskThreadFactory;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class ScheduledExecutorManager implements ScheduledExecutorService {

    private static final class InstanceHolder {
        static final ScheduledExecutorManager INSTANCE = new ScheduledExecutorManager();
    }

    private volatile ScheduledThreadPoolExecutor taskExecutor;

    private ScheduledExecutorManager() {
    }

    public static ScheduledExecutorManager getInstance() {
        return InstanceHolder.INSTANCE;
    }

    private ScheduledThreadPoolExecutor executor() {
        ScheduledThreadPoolExecutor exec = this.taskExecutor;
        if (exec == null) {
            synchronized (this) {
                exec = this.taskExecutor;
                if (exec == null) {
                    exec = new ScheduledThreadPoolExecutor(4);
                    exec.setThreadFactory(new TaskThreadFactory("tars-schedule-executor-"));
                    exec.setRemoveOnCancelPolicy(true);
                    this.taskExecutor = exec;
                }
            }
        }
        return exec;
    }

    @Override
    public void shutdown() {
        ScheduledThreadPoolExecutor exec = this.taskExecutor;
        if (exec != null) {
            exec.shutdown();
        }
    }

    @Override
    public List<Runnable> shutdownNow() {
        ScheduledThreadPoolExecutor exec = this.taskExecutor;
        return exec != null ? exec.shutdownNow() : Collections.emptyList();
    }

    @Override
    public boolean isShutdown() {
        ScheduledThreadPoolExecutor exec = this.taskExecutor;
        return exec != null && exec.isShutdown();
    }

    @Override
    public boolean isTerminated() {
        ScheduledThreadPoolExecutor exec = this.taskExecutor;
        return exec == null || exec.isTerminated();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        ScheduledThreadPoolExecutor exec = this.taskExecutor;
        return exec == null || exec.awaitTermination(timeout, unit);
    }

    @Override
    public <T> Future<T> submit(Callable<T> task) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        return exec.submit(task);
    }

    @Override
    public <T> Future<T> submit(Runnable task, T result) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        return exec.submit(task, result);
    }

    @Override
    public Future<?> submit(Runnable task) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        return exec.submit(task);
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) throws InterruptedException {
        return executor().invokeAll(tasks);
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit)
            throws InterruptedException {
        return executor().invokeAll(tasks, timeout, unit);
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks) throws InterruptedException, ExecutionException {
        return executor().invokeAny(tasks);
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException {
        return executor().invokeAny(tasks, timeout, unit);
    }

    @Override
    public void execute(Runnable command) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        exec.execute(command);
    }

    @Override
    public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        return exec.schedule(command, delay, unit);
    }

    @Override
    public <V> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        return exec.schedule(callable, delay, unit);
    }

    @Override
    public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period, TimeUnit unit) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        return exec.scheduleAtFixedRate(command, initialDelay, period, unit);
    }

    @Override
    public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) {
        ScheduledThreadPoolExecutor exec = executor();
        checkMaxSize(exec);
        return exec.scheduleWithFixedDelay(command, initialDelay, delay, unit);
    }

    private void checkMaxSize(ScheduledThreadPoolExecutor exec) throws RejectedExecutionException {
        int maxQueueSize = Constants.default_background_queuesize;
        if (exec.getQueue().size() >= maxQueueSize) {
            throw new RejectedExecutionException("the queue is full, the max queue size is " + maxQueueSize);
        }
    }
}
