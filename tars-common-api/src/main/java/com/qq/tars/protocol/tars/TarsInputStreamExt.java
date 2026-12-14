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

package com.qq.tars.protocol.tars;

import com.qq.tars.common.util.BeanAccessor;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.tars.support.TarsStructInfo;
import com.qq.tars.protocol.tars.support.TarsStrutPropertyInfo;
import com.qq.tars.protocol.util.TarsHelper;
import sun.misc.Unsafe;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@SuppressWarnings("unchecked")
public class TarsInputStreamExt {

    private static final Unsafe UNSAFE = BeanAccessor.getUnsafeInstance();

    public static <T> T read(T e, int tag, boolean isRequire, TarsInputStream jis) {
        TarsStructInfo info = TarsHelper.getStructInfo(e.getClass());

        if (info == null) {
            throw new TarsDecodeException("the JavaBean[" + e.getClass().getSimpleName() + "] no annotation Struct");
        }

        byte headType = jis.skipToTagAndReadType(tag);
        if (headType >= 0) {
            if (headType != TarsStructBase.STRUCT_BEGIN) {
                throw new TarsDecodeException("type mismatch.");
            }

            T result = (T) info.newInstance();
            TarsStrutPropertyInfo[] properties = info.getProperties();
            if (properties != null && properties.length > 0) {
                final Unsafe unsafe = UNSAFE;
                for (int i = 0; i < properties.length; i++) {
                    TarsStrutPropertyInfo p = properties[i];
                    int order = p.getOrder();
                    boolean req = p.isRequire();
                    long offset = p.getFieldOffset();
                    if (unsafe != null && offset >= 0L) {
                        switch (p.getTypeCode()) {
                            case TarsStrutPropertyInfo.TYPE_INT: {
                                int cur = unsafe.getInt(result, offset);
                                int val = jis.read(cur, order, req);
                                if (val != cur) {
                                    unsafe.putInt(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_LONG: {
                                long cur = unsafe.getLong(result, offset);
                                long val = jis.read(cur, order, req);
                                if (val != cur) {
                                    unsafe.putLong(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_BOOLEAN: {
                                boolean cur = unsafe.getBoolean(result, offset);
                                boolean val = jis.read(cur, order, req);
                                if (val != cur) {
                                    unsafe.putBoolean(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_BYTE: {
                                byte cur = unsafe.getByte(result, offset);
                                byte val = jis.read(cur, order, req);
                                if (val != cur) {
                                    unsafe.putByte(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_SHORT: {
                                short cur = unsafe.getShort(result, offset);
                                short val = jis.read(cur, order, req);
                                if (val != cur) {
                                    unsafe.putShort(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_FLOAT: {
                                float cur = unsafe.getFloat(result, offset);
                                float val = jis.read(cur, order, req);
                                unsafe.putFloat(result, offset, val);
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_DOUBLE: {
                                double cur = unsafe.getDouble(result, offset);
                                double val = jis.read(cur, order, req);
                                unsafe.putDouble(result, offset, val);
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_STRING: {
                                String cur = (String) unsafe.getObject(result, offset);
                                String val = jis.read(cur, order, req);
                                if (val != cur) {
                                    unsafe.putObject(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_BYTES: {
                                byte[] val = jis.read((byte[]) null, order, req);
                                if (val != null) {
                                    unsafe.putObject(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_LIST: {
                                Object val = jis.readArray((List<?>) p.getStamp(), order, req);
                                if (val != null) {
                                    unsafe.putObject(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_MAP: {
                                HashMap<?, ?> val = jis.readMapOrNull((Map<?, ?>) p.getStamp(), order, req);
                                if (val != null) {
                                    unsafe.putObject(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_TARS_STRUCT: {
                                TarsStructBase val = jis.read((TarsStructBase) p.getStamp(), order, req);
                                if (val != null) {
                                    unsafe.putObject(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_EXT_STRUCT: {
                                Object val = read(p.getStamp(), order, req, jis);
                                if (val != null) {
                                    unsafe.putObject(result, offset, val);
                                }
                                break;
                            }
                            case TarsStrutPropertyInfo.TYPE_CHAR: {
                                if (jis.skipToTag(order)) {
                                    Object val = jis.read(p.getStamp(), order, req);
                                    unsafe.putChar(result, offset, ((Character) val).charValue());
                                } else if (req) {
                                    throw new TarsDecodeException("require field not exist.");
                                }
                                break;
                            }
                            default: {
                                if (jis.skipToTag(order)) {
                                    Object val = jis.read(p.getStamp(), order, req);
                                    unsafe.putObject(result, offset, val);
                                } else if (req) {
                                    throw new TarsDecodeException("require field not exist.");
                                }
                                break;
                            }
                        }
                    } else {
                        if (jis.skipToTag(order)) {
                            Object value = jis.read(p.getStamp(), order, req);
                            BeanAccessor.setBeanValue(result, p.getName(), value);
                        } else if (req) {
                            throw new TarsDecodeException("require field not exist.");
                        }
                    }
                }
            }
            jis.skipToStructEnd();
            return result;

        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return null;
    }
}
