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

package com.qq.tars.protocol.util;

import com.google.common.collect.ImmutableMap;
import com.qq.tars.common.support.Holder;
import com.qq.tars.common.util.BeanAccessor;
import com.qq.tars.common.util.CommonUtils;
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.annotation.Servant;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.tars.annotation.TarsCallback;
import com.qq.tars.protocol.tars.annotation.TarsContext;
import com.qq.tars.protocol.tars.annotation.TarsHolder;
import com.qq.tars.protocol.tars.annotation.TarsMethod;
import com.qq.tars.protocol.tars.annotation.TarsMethodParameter;
import com.qq.tars.protocol.tars.annotation.TarsRouteKey;
import com.qq.tars.protocol.tars.annotation.TarsStruct;
import com.qq.tars.protocol.tars.annotation.TarsStructProperty;
import com.qq.tars.protocol.tars.support.TarsMethodInfo;
import com.qq.tars.protocol.tars.support.TarsMethodParameterInfo;
import com.qq.tars.protocol.tars.support.TarsStructInfo;
import com.qq.tars.protocol.tars.support.TarsStrutPropertyInfo;
import sun.misc.Unsafe;

import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public class TarsHelper {

    public final static int PACKAGE_MAX_LENGTH = 10 * 1024 * 1024;
    public final static int HEAD_SIZE = 4;

    ////////////////////////////////////////////////////////////////
    // 定义协议的版本号
    public static final short VERSION = 0x01;
    public static final short VERSION2 = 0x02;
    public static final short VERSION3 = 0x03;
    public static final short VERSIONJSON = 0x05;

    ////////////////////////////////////////////////////////////////
    // 定义消息的类型
    public static final byte NORMAL = 0x00;
    public static final byte ONEWAY = 0x01;

    ////////////////////////////////////////////////////////////////
    // TARS定义的返回码
    public final static int SERVERSUCCESS = 0;
    public final static int SERVERDECODEERR = -1;
    public final static int SERVERENCODEERR = -2;
    public final static int SERVERNOFUNCERR = -3;
    public final static int SERVERNOSERVANTERR = -4;
    public final static int SERVERRESETGRID = -5;
    public final static int SERVERQUEUETIMEOUT = -6;
    public final static int ASYNCCALLTIMEOUT = -7;
    public final static int INVOKETIMEOUT = -7;
    public final static int PROXYCONNECTERR = -8;
    public static final int SERVEROVERLOAD = -9;
    public static final int ADAPTERNULL = -10;

    public final static int SERVERUNCATCHEDERR = -98;
    public final static int SERVERUNKNOWNERR = -99;

    /////////////////////////////////////////////////////////////////
    // 定义按位的消息状态类型,可复合
    public static final int MESSAGETYPENULL = 0x00;
    public static final int MESSAGETYPEHASH = 0x01;
    public static final int MESSAGETYPEGRID = 0x02;
    public static final int MESSAGETYPEDYED = 0x04;
    public static final int MESSAGETYPESAMPLE = 0x08;
    public static final int MESSAGETYPEASYNC = 0x10;
    public static final int MESSAGETYPELOADED = 0x20;

    /////////////////////////////////////////////////////////////////

    public static final String STATUS_RESULT_CODE = "STATUS_RESULT_CODE";
    public static final String STATUS_RESULT_DESC = "STATUS_RESULT_DESC";

    public static final Boolean STAMP_BOOLEAN = Boolean.TRUE;
    public static final Byte STAMP_BYTE = (byte) 0;
    public static final Short STAMP_SHORT = (short) 0;
    public static final Float STAMP_FLOAT = (float) 0;
    public static final Integer STAMP_INT = 0;
    public static final Long STAMP_LONG = 0L;
    public static final Double STAMP_DOUBLE = (double) 0;
    public static final String STAMP_STRING = "";

    public static final boolean[] STAMP_BOOLEAN_ARRAY = new boolean[] { true };
    public static final byte[] STAMP_BYTE_ARRAY = new byte[] { 0 };
    public static final short[] STAMP_SHORT_ARRAY = new short[] { 0 };
    public static final int[] STAMP_INT_ARRAY = new int[] { 0 };
    public static final long[] STAMP_LONG_ARRAY = new long[] { 0 };
    public static final float[] STAMP_FLOAT_ARRAY = new float[] { 0 };
    public static final double[] STAMP_DOUBLE_ARRAY = new double[] { 0 };
    public static final Map<String, String> STAMP_MAP = ImmutableMap.of("", "");

    private static final ClassValue<TarsStructInfo> tarsStructCache = new ClassValue<TarsStructInfo>() {
        @Override
        protected TarsStructInfo computeValue(Class<?> clazz) {
            return buildStructInfo(clazz);
        }
    };

    private static Comparator<Field> tarsStructFieldsListComparator = (one, other) -> {
        TarsStructProperty oneProperty = one.getAnnotation(TarsStructProperty.class);
        TarsStructProperty otherProperty = other.getAnnotation(TarsStructProperty.class);
        if (oneProperty.order() == otherProperty.order()) {
            throw new RuntimeException(
                    "Field[" + one.getName() + "] , Field[" + other.getName() + "] order is:" + oneProperty.order());
        }
        return oneProperty.order() - otherProperty.order();
    };

    private static Map<Class<?>, Object> stampCache = new ConcurrentHashMap<Class<?>, Object>();

    public static Object getJavaBaseOrArrayOrJavaBeanStamp(Class<?> clazz) {
        if (clazz == boolean.class || clazz == Boolean.class) {
            return STAMP_BOOLEAN;
        } else if (clazz == byte.class || clazz == Byte.class) {
            return STAMP_BYTE;
        } else if (clazz == short.class || clazz == Short.class) {
            return STAMP_SHORT;
        } else if (clazz == int.class || clazz == Integer.class) {
            return STAMP_INT;
        } else if (clazz == long.class || clazz == Long.class) {
            return STAMP_LONG;
        } else if (clazz == float.class || clazz == Float.class) {
            return STAMP_FLOAT;
        } else if (clazz == double.class || clazz == Double.class) {
            return STAMP_DOUBLE;
        } else if (clazz == String.class) {
            return STAMP_STRING;
        } else if (clazz == boolean[].class) {
            return STAMP_BOOLEAN_ARRAY;
        } else if (clazz == byte[].class) {
            return STAMP_BYTE_ARRAY;
        } else if (clazz == short[].class) {
            return STAMP_SHORT_ARRAY;
        } else if (clazz == int[].class) {
            return STAMP_INT_ARRAY;
        } else if (clazz == long[].class) {
            return STAMP_LONG_ARRAY;
        } else if (clazz == float[].class) {
            return STAMP_FLOAT_ARRAY;
        } else if (clazz == double[].class) {
            return STAMP_DOUBLE_ARRAY;
        }

        Object stamp = stampCache.get(clazz);
        if (stamp == null) {
            if (clazz.isArray()) {
                Class<?> componentType = clazz.getComponentType();
                Object[] array = (Object[]) Array.newInstance(componentType, 1);
                Object e = getJavaBaseOrArrayOrJavaBeanStamp(componentType);
                array[0] = e;
                stamp = array;
            } else {
                stamp = CommonUtils.newInstance(clazz);
            }
            stampCache.put(clazz, stamp);
        }
        return stamp;
    }

    public static String getParameterName(Annotation[] annotations) {
        for (Annotation annotation : annotations) {
            if (annotation.annotationType() == TarsMethodParameter.class) {
                TarsMethodParameter parameter = (TarsMethodParameter) annotation;
                return parameter.name();
            } else if (annotation.annotationType() == TarsHolder.class) {
                TarsHolder tarsHolder = (TarsHolder) annotation;
                return tarsHolder.name();
            }
        }
        return null;
    }

    public static Object getParameterStamp(Type type) {
        if (type instanceof Class<?>) {
            Class<?> clazz = (Class<?>) type;
            if (CommonUtils.isJavaBase(clazz) || clazz.isArray() || isStruct(clazz)) {
                return getJavaBaseOrArrayOrJavaBeanStamp((Class<?>) type);
            } else {
                return clazz;
                // throw new RuntimeException("the class: " + clazz + " not a exact class,
                // please check it.");
            }
        } else if (type instanceof ParameterizedType) {
            ParameterizedType parameterizedType = (ParameterizedType) type;
            Class<?> clazz = (Class<?>) parameterizedType.getRawType();
            if (isStruct(clazz)) {
                return getJavaBaseOrArrayOrJavaBeanStamp((Class<?>) type);
            } else if (isMap(clazz)) {
                Type[] types = parameterizedType.getActualTypeArguments();
                Type keyType = types[0];
                Type valueType = types[1];

                Object key = getParameterStamp(keyType);
                Object value = getParameterStamp(valueType);
                Map<Object, Object> map = new HashMap<Object, Object>(1);
                map.put(key, value);
                return map;
            } else if (isCollection(clazz)) {
                Type[] types = parameterizedType.getActualTypeArguments();
                Type valueType = types[0];
                Object e = getParameterStamp(valueType);
                List<Object> list = new ArrayList<Object>(1);
                list.add(e);
                return list;
            } else if (isHolder(clazz)) {
                Type[] types = parameterizedType.getActualTypeArguments();
                if (Holder.class == clazz) {
                    return getParameterStamp(types[0]);
                } else {
                    throw new RuntimeException(
                            "getStamp for Holder Not Implement Yet, parameterizedType=" + parameterizedType);
                }
            }
        } else if (type instanceof GenericArrayType) {
            GenericArrayType genericArrayType = (GenericArrayType) type;
            Type componentType = genericArrayType.getGenericComponentType();
            Object component = getParameterStamp(componentType);
            Object[] array = (Object[]) Array.newInstance(component.getClass(), 1);
            array[0] = component;
            return array;
        }
        throw new RuntimeException("Generic Type: " + type + " no permission, please check it.");
    }

    public static Object getNewParameterStamp(Type type) {
        if (type instanceof Class<?>) {
            Class<?> clazz = (Class<?>) type;
            if (CommonUtils.isJavaBase(clazz) || clazz.isArray() || isStruct(clazz)) {
                return getNewJavaBaseOrArrayOrJavaBeanStamp((Class<?>) type);
            } else {
                return clazz;
            }
        } else if (type instanceof ParameterizedType) {
            ParameterizedType parameterizedType = (ParameterizedType) type;
            Class<?> clazz = (Class<?>) parameterizedType.getRawType();
            if (isStruct(clazz)) {
                return getNewJavaBaseOrArrayOrJavaBeanStamp((Class<?>) type);
            } else if (isMap(clazz)) {
                Type[] types = parameterizedType.getActualTypeArguments();
                Type keyType = types[0];
                Type valueType = types[1];

                Object key = getNewParameterStamp(keyType);
                Object value = getNewParameterStamp(valueType);
                Map<Object, Object> map = new HashMap<Object, Object>(1);
                map.put(key, value);
                return map;
            } else if (isCollection(clazz)) {
                Type[] types = parameterizedType.getActualTypeArguments();
                Type valueType = types[0];
                Object e = getNewParameterStamp(valueType);
                List<Object> list = new ArrayList<Object>(1);
                list.add(e);
                return list;
            } else if (isHolder(clazz)) {
                Type[] types = parameterizedType.getActualTypeArguments();
                if (Holder.class == clazz) {
                    return getNewParameterStamp(types[0]);
                } else {
                    throw new RuntimeException(
                            "getStamp for Holder Not Implement Yet, parameterizedType=" + parameterizedType);
                }
            }
        } else if (type instanceof GenericArrayType) {
            GenericArrayType genericArrayType = (GenericArrayType) type;
            Type componentType = genericArrayType.getGenericComponentType();
            Object component = getNewParameterStamp(componentType);
            Object[] array = (Object[]) Array.newInstance(component.getClass(), 1);
            array[0] = component;
            return array;
        }
        throw new RuntimeException("Generic Type: " + type + " no permission, please check it.");
    }

    public static TarsMethodParameterInfo createParameterInfo(Type genericParameterType) {
        if (genericParameterType == null) {
            throw new NullPointerException("genericParameterType is null.");
        }

        TarsMethodParameterInfo parameterInfo = new TarsMethodParameterInfo();
        Object stamp = getParameterStamp(genericParameterType);
        parameterInfo.setStamp(stamp);
        return parameterInfo;
    }

    public static Object getNewJavaBaseOrArrayOrJavaBeanStamp(Class<?> clazz) {
        if (clazz == boolean.class || clazz == Boolean.class) {
            return new Boolean(true);
        } else if (clazz == byte.class || clazz == Byte.class) {
            return Byte.valueOf((byte) 0);
        } else if (clazz == short.class || clazz == Short.class) {
            return Short.valueOf((short) 0);
        } else if (clazz == int.class || clazz == Integer.class) {
            return Integer.valueOf(0);
        } else if (clazz == long.class || clazz == Long.class) {
            return Long.valueOf(0);
        } else if (clazz == float.class || clazz == Float.class) {
            return Float.valueOf(0);
        } else if (clazz == double.class || clazz == Double.class) {
            return Double.valueOf(0);
        } else if (clazz == String.class) {
            return new String("");
        } else if (clazz == boolean[].class) {
            return new boolean[] { true };
        } else if (clazz == byte[].class) {
            return new byte[] { 0 };
        } else if (clazz == short[].class) {
            return new short[] { 0 };
        } else if (clazz == int[].class) {
            return new int[] { 0 };
        } else if (clazz == long[].class) {
            return new long[] { 0 };
        } else if (clazz == float[].class) {
            return new float[] { 0 };
        } else if (clazz == double[].class) {
            return new double[] { 0 };
        }

        Object stamp = null;
        if (stamp == null) {
            if (clazz.isArray()) {
                Class<?> componentType = clazz.getComponentType();
                Object[] array = (Object[]) Array.newInstance(componentType, 1);
                Object e = getNewJavaBaseOrArrayOrJavaBeanStamp(componentType);
                array[0] = e;
                stamp = array;
            } else {
                stamp = CommonUtils.newInstance(clazz);
            }
        }
        return stamp;
    }

    public static TarsStructInfo getStructInfo(Class<?> clazz) {
        return tarsStructCache.get(clazz);
    }

    private static TarsStructInfo buildStructInfo(Class<?> clazz) {
        TarsStructInfo tarsStructInfo = new TarsStructInfo();
        MethodHandle ctorHandle = resolveNoArgConstructor(clazz);
        tarsStructInfo.setConstructor(clazz, ctorHandle);

        Field[] fields = clazz.getDeclaredFields();
        if (!CommonUtils.isEmptyArray(fields)) {
            List<Field> fieldList = new ArrayList<Field>(fields.length);

            for (Field field : fields) {
                if (field.isAnnotationPresent(TarsStructProperty.class))
                    fieldList.add(field);
            }

            try {
                fieldList.sort(tarsStructFieldsListComparator);
            } catch (Exception e) {
                throw new RuntimeException(
                        "class[" + clazz + "] , Annotation StructProperty order error: " + e.getMessage(),
                        e);
            }

            List<TarsStrutPropertyInfo> propertyList = new ArrayList<TarsStrutPropertyInfo>(
                    fieldList.size());
            Object bean = fieldList.isEmpty() ? null : tarsStructInfo.newInstance();
            Unsafe unsafe = BeanAccessor.getUnsafeInstance();
            for (Field field : fieldList) {
                TarsStrutPropertyInfo propertyInfo = new TarsStrutPropertyInfo();
                Type type = field.getGenericType();
                Object stamp = null;
                try {
                    stamp = getParameterStamp(type);
                } catch (Exception e) {
                    throw new RuntimeException("class[" + clazz + "] , Field[" + field.getName()
                            + "] create stamp failed:" + e.getMessage(), e);
                }
                propertyInfo.setStamp(stamp);
                propertyInfo.setName(field.getName());

                TarsStructProperty propertyAnnotation = field.getAnnotation(TarsStructProperty.class);
                int order = propertyAnnotation.order();
                propertyInfo.setOrder(order);
                propertyInfo.setRequire(propertyAnnotation.isRequire());
                propertyInfo.setComment(propertyAnnotation.comment());

                int mods = field.getModifiers();
                if (unsafe != null && !Modifier.isStatic(mods) && !Modifier.isFinal(mods)
                        && !BeanAccessor.SERIAL_VERSION_UID.equals(field.getName())) {
                    propertyInfo.setFieldOffset(unsafe.objectFieldOffset(field));
                }
                propertyInfo.setTypeCode(resolvePropertyTypeCode(field.getType(), stamp));

                propertyInfo.setDefaultValue(
                        getPropertyDefaultValue(BeanAccessor.getBeanValue(bean, field.getName())));

                propertyList.add(propertyInfo);
            }
            tarsStructInfo.setPropertyList(propertyList);
            TarsStruct struct = clazz.getAnnotation(TarsStruct.class);
            if (struct != null) {
                String comment = struct.comment();
                if (!CommonUtils.isEmpty(comment)) {
                    tarsStructInfo.setComment(comment);
                }
            }
        }
        return tarsStructInfo;
    }

    private static MethodHandle resolveNoArgConstructor(Class<?> clazz) {
        try {
            return MethodHandles.publicLookup()
                    .findConstructor(clazz, MethodType.methodType(void.class))
                    .asType(MethodType.methodType(Object.class));
        } catch (Throwable ignored) {
        }
        try {
            Constructor<?> ctor = clazz.getDeclaredConstructor();
            ctor.setAccessible(true);
            return MethodHandles.lookup()
                    .unreflectConstructor(ctor)
                    .asType(MethodType.methodType(Object.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte resolvePropertyTypeCode(Class<?> fieldType, Object stamp) {
        if (fieldType == int.class) {
            return TarsStrutPropertyInfo.TYPE_INT;
        } else if (fieldType == long.class) {
            return TarsStrutPropertyInfo.TYPE_LONG;
        } else if (fieldType == boolean.class) {
            return TarsStrutPropertyInfo.TYPE_BOOLEAN;
        } else if (fieldType == byte.class) {
            return TarsStrutPropertyInfo.TYPE_BYTE;
        } else if (fieldType == short.class) {
            return TarsStrutPropertyInfo.TYPE_SHORT;
        } else if (fieldType == float.class) {
            return TarsStrutPropertyInfo.TYPE_FLOAT;
        } else if (fieldType == double.class) {
            return TarsStrutPropertyInfo.TYPE_DOUBLE;
        } else if (fieldType == char.class) {
            return TarsStrutPropertyInfo.TYPE_CHAR;
        } else if (fieldType == String.class) {
            return TarsStrutPropertyInfo.TYPE_STRING;
        } else if (fieldType == byte[].class) {
            return TarsStrutPropertyInfo.TYPE_BYTES;
        } else if ((fieldType == List.class || fieldType == ArrayList.class || fieldType == Collection.class)
                && stamp instanceof List) {
            return TarsStrutPropertyInfo.TYPE_LIST;
        } else if ((fieldType == Map.class || fieldType == HashMap.class) && stamp instanceof Map) {
            return TarsStrutPropertyInfo.TYPE_MAP;
        } else if (TarsStructBase.class.isAssignableFrom(fieldType) && stamp instanceof TarsStructBase) {
            return TarsStrutPropertyInfo.TYPE_TARS_STRUCT;
        } else if (isStruct(fieldType) && !TarsStructBase.class.isAssignableFrom(fieldType)
                && stamp != null && stamp.getClass() == fieldType) {
            return TarsStrutPropertyInfo.TYPE_EXT_STRUCT;
        }
        return TarsStrutPropertyInfo.TYPE_OBJECT;
    }

    public static Map<Method, TarsMethodInfo> getMethodInfo(Class<?> api, String objectName) {
        Method[] methods = api.getDeclaredMethods();
        Map<Method, TarsMethodInfo> methodMap = new HashMap<Method, TarsMethodInfo>(methods.length);
        for (Method method : methods) {
            if (method == null) {
                continue;
            }

            TarsMethodInfo methodInfo = getMethodInfo(api, method, objectName);
            if (methodInfo != null) {
                methodMap.put(method, methodInfo);
            }
        }
        return methodMap;
    }

    public static TarsMethodInfo getMethodInfo(Class<?> api, Method method, String objectName) {
        if (!isServant(api) && !isCallback(api)) {
            return null;
        }

        TarsMethodInfo methodInfo = new TarsMethodInfo();
        methodInfo.setServiceName(objectName);
        methodInfo.setMethod(method);

        Type[] genericParameterTypes = method.getGenericParameterTypes();
        TarsMethod tarsMethod = method.getAnnotation(TarsMethod.class);
        if (tarsMethod != null && !CommonUtils.isEmpty(tarsMethod.comment())) {
            methodInfo.setComment(tarsMethod.comment());
        }
        List<TarsMethodParameterInfo> parametersList = new ArrayList<TarsMethodParameterInfo>(
                genericParameterTypes.length);
        methodInfo.setParametersList(parametersList);
        int order = 0;
        Annotation[][] allParameterAnnotations = method.getParameterAnnotations();
        for (Type genericParameterType : genericParameterTypes) {
            String name = getParameterName(allParameterAnnotations[order]);
            if (name == null) {
                name = "args" + order;
            }
            TarsMethodParameterInfo parameterInfo = new TarsMethodParameterInfo();
            parametersList.add(parameterInfo);
            try {
                parameterInfo.setType(genericParameterType);
                parameterInfo.setName(name);
                parameterInfo.setOrder(isAsync(method.getName()) ? order : order + 1);
                parameterInfo.setAnnotations(allParameterAnnotations[order]);
                if (!isCallback(allParameterAnnotations[order])) {
                    parameterInfo.setStamp(TarsHelper.getParameterStamp(genericParameterType));
                }

                if (isRoutekey(allParameterAnnotations[order])) {
                    methodInfo.setRouteKeyIndex(order);
                }
            } catch (Exception e) {
                throw new RuntimeException("failed to create parameter info:" + method + ", index=[" + order + "]", e);
            }
            order++;
        }
        Type returnType = method.getGenericReturnType();
        Type returnOriginType = method.getReturnType();

        if (returnOriginType == CompletableFuture.class) {
            ParameterizedType parameterizedType = (ParameterizedType) method.getGenericReturnType();
            Type actualReturnType = parameterizedType.getActualTypeArguments()[0];
            if (actualReturnType != Void.class && actualReturnType != void.class) {
                TarsMethodParameterInfo returnInfo = new TarsMethodParameterInfo();
                returnInfo.setStamp(TarsHelper.getParameterStamp(actualReturnType));
                returnInfo.setName("result");
                returnInfo.setOrder(0);
                returnInfo.setType(actualReturnType);
                methodInfo.setReturnInfo(returnInfo);
            }
        } else if (returnType != void.class) {
            TarsMethodParameterInfo returnInfo = new TarsMethodParameterInfo();
            returnInfo.setStamp(TarsHelper.getParameterStamp(returnType));
            returnInfo.setName("result");
            returnInfo.setOrder(0);
            returnInfo.setType(returnType);
            methodInfo.setReturnInfo(returnInfo);
        }
        return methodInfo;
    }

    public static boolean isAsync(String methodName) {
        return methodName != null && methodName.startsWith(Constants.TARS_METHOD_ASYNC_START_WITH);
    }

    public static boolean isPromiseFuture(String methodName) {
        return methodName != null && methodName.startsWith(Constants.TARS_METHOD_PROMISE_START_WITH);
    }

    public static boolean isPing(String methodName) {
        return methodName != null && methodName.equals("tars_ping");
    }

    public static boolean isHolder(Annotation[] annotations) {
        if (annotations == null || annotations.length < 0) {
            return false;
        }
        for (Annotation annotation : annotations) {
            if (annotation.annotationType() == TarsHolder.class) {
                return true;
            }
        }
        return false;
    }

    public static String getHolderName(Annotation[] annotations) {
        for (Annotation annotation : annotations) {
            if (annotation.annotationType() == TarsHolder.class) {
                TarsHolder holder = (TarsHolder) annotation;
                return holder.name();
            }
        }
        return null;
    }

    public static boolean isCallback(Annotation[] annotations) {
        if (annotations == null || annotations.length < 0) {
            return false;
        }
        for (Annotation annotation : annotations) {
            if (annotation.annotationType() == TarsCallback.class) {
                return true;
            }
        }
        return false;
    }

    public static boolean isParameter(Annotation[] annotations) {
        if (annotations == null || annotations.length < 0) {
            return false;
        }
        for (Annotation annotation : annotations) {
            if (annotation.annotationType() == TarsMethodParameter.class) {
                return true;
            }
        }
        return false;
    }

    public static boolean isContext(Annotation[] annotations) {
        if (annotations == null || annotations.length < 0) {
            return false;
        }
        for (Annotation annotation : annotations) {
            if (annotation.annotationType() == TarsContext.class) {
                return true;
            }
        }
        return false;
    }

    public static boolean isRoutekey(Annotation[] annotations) {
        if (annotations == null || annotations.length < 0) {
            return false;
        }
        for (Annotation annotation : annotations) {
            if (annotation.annotationType() == TarsRouteKey.class) {
                return true;
            }
        }
        return false;
    }

    public static boolean isStruct(Class<?> clazz) {
        boolean isStruct = clazz.isAnnotationPresent(TarsStruct.class);
        // if (isStruct) {
        // getStructInfo(clazz);
        // }
        return isStruct;
    }

    public static boolean isServant(Class<?> apiClass) {
        return apiClass.isAnnotationPresent(Servant.class);
    }

    public static boolean isCallback(Class<?> apiClass) {
        return apiClass.isAnnotationPresent(TarsCallback.class);
    }

    public static boolean isHolder(Class<?> clazz) {
        return Holder.class.isAssignableFrom(clazz);
    }

    public static boolean isMap(Class<?> clazz) {
        return Map.class.isAssignableFrom(clazz);
    }

    public static boolean isVector(Class<?> clazz) {
        return clazz.isArray() || isCollection(clazz);
    }

    public static boolean isCollection(Class<?> clazz) {
        return Collection.class.isAssignableFrom(clazz);
    }

    public static String getDataType(Class<?> clazz) {
        if (clazz == boolean.class || clazz == Boolean.class) {
            return "bool";
        } else if (clazz == byte.class || clazz == Byte.class) {
            return "byte";
        } else if (clazz == short.class || clazz == Short.class) {
            return "short";
        } else if (clazz == int.class || clazz == Integer.class) {
            return "int";
        } else if (clazz == long.class || clazz == Long.class) {
            return "long";
        } else if (clazz == float.class || clazz == Float.class) {
            return "float";
        } else if (clazz == double.class || clazz == Double.class) {
            return "double";
        } else if (clazz == String.class) {
            return "string";
        } else if (isStruct(clazz)) {
            return clazz.getSimpleName();
        } else if (isCollection(clazz) || clazz.isArray()) {
            return "vector";
        } else if (isMap(clazz)) {
            return "map";
        }
        return null;
    }

    public static Object getJavaBaseArrayType(Object stamp) {
        if (STAMP_BOOLEAN_ARRAY == stamp) {
            return STAMP_BOOLEAN;
        } else if (STAMP_BYTE_ARRAY == stamp) {
            return STAMP_BYTE;
        } else if (STAMP_SHORT_ARRAY == stamp) {
            return STAMP_SHORT;
        } else if (STAMP_INT_ARRAY == stamp) {
            return STAMP_INT;
        } else if (STAMP_LONG_ARRAY == stamp) {
            return STAMP_LONG;
        } else if (STAMP_FLOAT_ARRAY == stamp) {
            return STAMP_FLOAT;
        } else if (STAMP_DOUBLE_ARRAY == stamp) {
            return STAMP_DOUBLE;
        }
        return null;
    }

    public static Object getPropertyDefaultValue(Object value) {
        if (value == null) {
            return null;
        } else if (value instanceof Integer && ((Integer) value).intValue() != 0) {
            return value;
        } else if (value instanceof Long && ((Long) value).intValue() != 0) {
            return value;
        } else if (value instanceof Double && ((Double) value).intValue() != 0) {
            return value;
        } else if (value instanceof Float && ((Float) value).intValue() != 0) {
            return value;
        } else if (value instanceof Short && ((Short) value).intValue() != 0) {
            return value;
        } else if (value instanceof Byte && ((Byte) value).intValue() != 0) {
            return value;
        } else if (value instanceof Boolean && ((Boolean) value).booleanValue()) {
            return value;
        } else if (value instanceof String) {
            return value;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static void setHolderValue(Object holder, Object value) throws Exception {
        if (holder instanceof Holder) {
            ((Holder<Object>) holder).value = value;
            return;
        }
        BeanAccessor.setBeanValue(holder, "value", value);
    }

    public static Object getHolderValue(Object holder) throws Exception {
        if (holder instanceof Holder) {
            return ((Holder<?>) holder).value;
        }
        return BeanAccessor.getBeanValue(holder, "value");
    }

}
