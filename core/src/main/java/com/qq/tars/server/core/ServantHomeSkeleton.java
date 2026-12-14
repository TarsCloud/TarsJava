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

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.ConcurrentHashMap;

public class ServantHomeSkeleton extends AppService {

    private String name = null;
    private Object servantImpl = null;
    private Class<?> apiClass = null;
    private volatile MethodInvoker fastInvoker = null;
    private final ConcurrentHashMap<Method, MethodInvoker> invokerCache = new ConcurrentHashMap<>();

    public ServantHomeSkeleton(String name, Object servantImpl, Class<?> apiClass, int loadLimit) {
        this.name = name;
        this.servantImpl = servantImpl;
        this.apiClass = apiClass;
    }

    public Object getServant() {
        return servantImpl;
    }

    public Object invoke(Method method, Object... args) throws Exception {
        Object value = null;
        try {
            preInvokeCapHomeSkeleton();
            value = getInvoker(method).invoke(this.servantImpl, args);
        } finally {
            Context<?, ?> context = ContextManager.getContext();
            if (context == null || !context.response().isAsyncMode()) {
                postInvokeCapHomeSkeleton();
            }
        }
        return value;
    }

    private MethodInvoker getInvoker(Method method) {
        MethodInvoker fast = this.fastInvoker;
        if (fast != null && fast.method == method) {
            return fast;
        }
        MethodInvoker invoker = invokerCache.get(method);
        if (invoker == null) {
            invoker = invokerCache.computeIfAbsent(method, this::createInvoker);
            if (fast == null) {
                this.fastInvoker = invoker;
            }
        }
        return invoker;
    }

    private MethodInvoker createInvoker(Method method) {
        return new MethodInvoker(method, this.servantImpl);
    }

    private static final class MethodInvoker {
        private static final byte FIX_NONE = 0;
        private static final byte FIX_SHORT = 1;
        private static final byte FIX_BYTE = 2;
        private static final byte FIX_CHAR = 3;
        private static final byte FIX_FLOAT = 4;

        final Method method;
        private final MethodHandle handle;
        private final int paramCount;
        private final boolean useSpreader;
        private final byte[] fixKinds;
        private final int[] primitiveIndices;
        private final Class<?>[] paramTypes;
        private final Class<?>[] boxedParamTypes;

        MethodInvoker(Method method, Object servantImpl) {
            this.method = method;
            Class<?>[] types = method.getParameterTypes();
            this.paramTypes = types;
            this.paramCount = types.length;
            this.useSpreader = paramCount > 6;

            byte[] kinds = null;
            int primitiveCount = 0;
            Class<?>[] boxed = paramCount > 0 ? new Class<?>[paramCount] : null;
            for (int i = 0; i < paramCount; i++) {
                Class<?> t = types[i];
                boxed[i] = boxType(t);
                if (t.isPrimitive()) {
                    primitiveCount++;
                    byte kind = FIX_NONE;
                    if (t == short.class) {
                        kind = FIX_SHORT;
                    } else if (t == byte.class) {
                        kind = FIX_BYTE;
                    } else if (t == char.class) {
                        kind = FIX_CHAR;
                    } else if (t == float.class) {
                        kind = FIX_FLOAT;
                    }
                    if (kind != FIX_NONE) {
                        if (kinds == null) {
                            kinds = new byte[paramCount];
                        }
                        kinds[i] = kind;
                    }
                }
            }
            this.fixKinds = kinds;
            this.boxedParamTypes = boxed;
            if (primitiveCount > 0) {
                int[] indices = new int[primitiveCount];
                int pos = 0;
                for (int i = 0; i < paramCount; i++) {
                    if (types[i].isPrimitive()) {
                        indices[pos++] = i;
                    }
                }
                this.primitiveIndices = indices;
            } else {
                this.primitiveIndices = null;
            }
            this.handle = buildHandle(method, servantImpl, paramCount);
        }

        private static MethodHandle buildHandle(Method method, Object servantImpl, int paramCount) {
            if (servantImpl == null) {
                return null;
            }
            boolean isStatic = Modifier.isStatic(method.getModifiers());
            if (!isStatic && !method.getDeclaringClass().isInstance(servantImpl)) {
                return null;
            }
            MethodHandle raw;
            try {
                raw = MethodHandles.publicLookup().unreflect(method);
            } catch (IllegalAccessException e) {
                try {
                    if (!method.canAccess(isStatic ? null : servantImpl)) {
                        method.setAccessible(true);
                    }
                    raw = MethodHandles.lookup().unreflect(method);
                } catch (Throwable ignored) {
                    return null;
                }
            } catch (Throwable ignored) {
                return null;
            }
            try {
                MethodHandle bound = isStatic ? raw : raw.bindTo(servantImpl);
                bound = bound.asFixedArity();
                if (paramCount == 0) {
                    return bound.asType(MethodType.methodType(Object.class));
                } else if (paramCount <= 6) {
                    return bound.asType(MethodType.genericMethodType(paramCount));
                } else {
                    return bound.asSpreader(Object[].class, paramCount)
                            .asType(MethodType.methodType(Object.class, Object[].class));
                }
            } catch (Throwable ignored) {
                return null;
            }
        }

        private static Class<?> boxType(Class<?> type) {
            if (!type.isPrimitive()) {
                return type;
            }
            if (type == int.class) return Integer.class;
            if (type == long.class) return Long.class;
            if (type == boolean.class) return Boolean.class;
            if (type == double.class) return Double.class;
            if (type == float.class) return Float.class;
            if (type == short.class) return Short.class;
            if (type == byte.class) return Byte.class;
            if (type == char.class) return Character.class;
            return type;
        }

        Object invoke(Object servantImpl, Object[] args) throws Exception {
            if (handle == null) {
                if (fixKinds != null && args != null && args.length == paramCount) {
                    fixParamValueTypes(args);
                }
                return method.invoke(servantImpl, args);
            }
            if (paramCount == 0) {
                if (args != null && args.length != 0) {
                    throw new IllegalArgumentException("wrong number of arguments: " + args.length + ", expected: 0");
                }
                try {
                    return handle.invokeExact();
                } catch (Throwable t) {
                    throw new InvocationTargetException(t);
                }
            }
            if (args == null || args.length != paramCount) {
                throw new IllegalArgumentException("wrong number of arguments: "
                        + (args == null ? 0 : args.length) + ", expected: " + paramCount);
            }
            if (fixKinds != null) {
                fixParamValueTypes(args);
            }
            if (primitiveIndices != null) {
                for (int idx : primitiveIndices) {
                    if (args[idx] == null) {
                        throw new IllegalArgumentException("null value for primitive parameter at index " + idx);
                    }
                }
            }
            try {
                if (useSpreader) {
                    return handle.invokeExact(args);
                }
                switch (paramCount) {
                    case 1:
                        return handle.invokeExact(args[0]);
                    case 2:
                        return handle.invokeExact(args[0], args[1]);
                    case 3:
                        return handle.invokeExact(args[0], args[1], args[2]);
                    case 4:
                        return handle.invokeExact(args[0], args[1], args[2], args[3]);
                    case 5:
                        return handle.invokeExact(args[0], args[1], args[2], args[3], args[4]);
                    case 6:
                        return handle.invokeExact(args[0], args[1], args[2], args[3], args[4], args[5]);
                    default:
                        return handle.invokeExact(args);
                }
            } catch (ClassCastException cce) {
                if (!argumentsMatchTypes(args)) {
                    throw new IllegalArgumentException("argument type mismatch", cce);
                }
                throw new InvocationTargetException(cce);
            } catch (Throwable t) {
                throw new InvocationTargetException(t);
            }
        }

        private void fixParamValueTypes(Object[] args) {
            for (int i = 0; i < fixKinds.length; i++) {
                byte kind = fixKinds[i];
                if (kind == FIX_NONE) {
                    continue;
                }
                Object val = args[i];
                if (val == null) {
                    continue;
                }
                switch (kind) {
                    case FIX_SHORT:
                        if (!(val instanceof Short)) {
                            args[i] = (val instanceof Number) ? ((Number) val).shortValue() : Short.valueOf(val.toString());
                        }
                        break;
                    case FIX_BYTE:
                        if (!(val instanceof Byte)) {
                            args[i] = (val instanceof Number) ? ((Number) val).byteValue() : Byte.valueOf(val.toString());
                        }
                        break;
                    case FIX_CHAR:
                        if (!(val instanceof Character)) {
                            args[i] = ((String) val).charAt(0);
                        }
                        break;
                    case FIX_FLOAT:
                        if (!(val instanceof Float)) {
                            args[i] = (val instanceof Number) ? ((Number) val).floatValue() : Float.valueOf(val.toString());
                        }
                        break;
                    default:
                        break;
                }
            }
        }

        private boolean argumentsMatchTypes(Object[] args) {
            for (int i = 0; i < paramCount; i++) {
                Object arg = args[i];
                if (arg == null) {
                    if (paramTypes[i].isPrimitive()) {
                        return false;
                    }
                } else if (!boxedParamTypes[i].isInstance(arg)) {
                    return false;
                }
            }
            return true;
        }
    }

    public void preInvokeCapHomeSkeleton() {
    }

    public void postInvokeCapHomeSkeleton() {
    }

    public Class<?> getApiClass() {
        return this.apiClass;
    }


    public String name() {
        return this.name;
    }


    private AppContext appContext;

    public void setAppContext(AppContext context) {
        appContext = context;
    }

    public AppContext getAppContext() {
        return appContext;
    }
}
