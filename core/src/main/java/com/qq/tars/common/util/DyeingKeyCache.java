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
package com.qq.tars.common.util;

import java.util.concurrent.ConcurrentHashMap;

public class DyeingKeyCache {

    private static final DyeingKeyCache instance = new DyeingKeyCache();

    private final ConcurrentHashMap<String, ConcurrentHashMap<String, String>> cache = new ConcurrentHashMap<>();

    private final Object writeLock = new Object();

    private volatile boolean empty = true;

    private DyeingKeyCache() {
    }

    public static DyeingKeyCache getInstance() {
        return instance;
    }

    public boolean isEmpty() {
        return empty;
    }

    public String get(String servantName, String interfaceName) {
        if (empty || servantName == null || interfaceName == null) {
            return null;
        }
        ConcurrentHashMap<String, String> columns = cache.get(servantName);
        return columns != null ? columns.get(interfaceName) : null;
    }

    public void set(String servantName, String interfaceName, String routeKey) {
        if (servantName == null || interfaceName == null) {
            return;
        }
        synchronized (writeLock) {
            if (routeKey == null) {
                ConcurrentHashMap<String, String> columns = cache.get(servantName);
                if (columns != null) {
                    columns.remove(interfaceName);
                    if (columns.isEmpty()) {
                        cache.remove(servantName);
                    }
                }
                empty = cache.isEmpty();
            } else {
                ConcurrentHashMap<String, String> columns = cache.get(servantName);
                if (columns == null) {
                    columns = new ConcurrentHashMap<>();
                    columns.put(interfaceName, routeKey);
                    cache.put(servantName, columns);
                } else {
                    columns.put(interfaceName, routeKey);
                }
                empty = false;
            }
        }
    }

    public void clear() {
        synchronized (writeLock) {
            cache.clear();
            empty = true;
        }
    }

}
