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
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.annotation.Servant;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.rpc.protocol.tars.TarsPacketHeader;
import com.qq.tars.protocol.tars.annotation.TarsCallback;
import com.qq.tars.protocol.tars.annotation.TarsStruct;

import java.util.Collection;
import java.util.Map;

public class TarsHelper {

    public final static int PACKAGE_MAX_LENGTH = TarsPacketHeader.MAX_LENGTH;
    public final static int HEAD_SIZE = TarsPacketHeader.LENGTH_BYTES;

    ////////////////////////////////////////////////////////////////
    // Protocol version constants
    public static final short VERSION = TarsPacketHeader.VERSION;
    public static final short VERSION2 = 0x02;
    public static final short VERSION3 = 0x03;
    public static final short VERSIONJSON = 0x05;

    ////////////////////////////////////////////////////////////////
    // Packet type constants
    public static final byte NORMAL = TarsPacketHeader.NORMAL;
    public static final byte ONEWAY = TarsPacketHeader.ONEWAY;

    ////////////////////////////////////////////////////////////////
    // Tars return codes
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
    // Bitwise message type flags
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

    public static boolean isAsync(String methodName) {
        return methodName != null && methodName.startsWith(Constants.TARS_METHOD_ASYNC_START_WITH);
    }

    public static boolean isPromiseFuture(String methodName) {
        return methodName != null && methodName.startsWith(Constants.TARS_METHOD_PROMISE_START_WITH);
    }

    public static boolean isPing(String methodName) {
        return methodName != null && methodName.equals(Constants.TARS_PING);
    }

    public static boolean isStruct(Class<?> clazz) {
        return clazz != null && (TarsStructBase.class.isAssignableFrom(clazz) || clazz.isAnnotationPresent(TarsStruct.class));
    }

    public static boolean isServant(Class<?> apiClass) {
        return apiClass != null && apiClass.isAnnotationPresent(Servant.class);
    }

    public static boolean isCallback(Class<?> apiClass) {
        return apiClass != null && apiClass.isAnnotationPresent(TarsCallback.class);
    }

    public static boolean isHolder(Class<?> clazz) {
        return clazz != null && Holder.class.isAssignableFrom(clazz);
    }

    public static boolean isMap(Class<?> clazz) {
        return clazz != null && Map.class.isAssignableFrom(clazz);
    }

    public static boolean isVector(Class<?> clazz) {
        return clazz != null && (clazz.isArray() || isCollection(clazz));
    }

    public static boolean isCollection(Class<?> clazz) {
        return clazz != null && Collection.class.isAssignableFrom(clazz);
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

    @SuppressWarnings("unchecked")
    public static void setHolderValue(Object holder, Object value) {
        if (holder instanceof Holder) {
            ((Holder<Object>) holder).value = value;
            return;
        }
        throw new IllegalArgumentException("Expected Holder instance, got: " + (holder == null ? "null" : holder.getClass().getName()));
    }

    public static Object getHolderValue(Object holder) {
        if (holder instanceof Holder) {
            return ((Holder<?>) holder).value;
        }
        throw new IllegalArgumentException("Expected Holder instance, got: " + (holder == null ? "null" : holder.getClass().getName()));
    }
}
