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
import com.qq.tars.protocol.tars.exc.TarsEncodeException;
import com.qq.tars.protocol.tars.support.TarsStructInfo;
import com.qq.tars.protocol.tars.support.TarsStrutPropertyInfo;
import com.qq.tars.protocol.util.TarsHelper;
import sun.misc.Unsafe;

import java.util.Collection;
import java.util.Map;

public class TarsOutputStreamExt {

    private static final Unsafe UNSAFE = BeanAccessor.getUnsafeInstance();

    public static void write(Object e, int tag, TarsOutputStream jos) {
        TarsStructInfo info = TarsHelper.getStructInfo(e.getClass());
        if (info == null) {
            throw new TarsEncodeException("the JavaBean[" + e.getClass().getSimpleName() + "] no annotation Struct");
        }
        jos.writeHead(TarsStructBase.STRUCT_BEGIN, tag);
        TarsStrutPropertyInfo[] properties = info.getProperties();
        if (properties != null && properties.length > 0) {
            final Unsafe unsafe = UNSAFE;
            for (int i = 0; i < properties.length; i++) {
                TarsStrutPropertyInfo p = properties[i];
                int order = p.getOrder();
                long offset = p.getFieldOffset();
                if (unsafe != null && offset >= 0L) {
                    switch (p.getTypeCode()) {
                        case TarsStrutPropertyInfo.TYPE_INT:
                            jos.write(unsafe.getInt(e, offset), order);
                            break;
                        case TarsStrutPropertyInfo.TYPE_LONG:
                            jos.write(unsafe.getLong(e, offset), order);
                            break;
                        case TarsStrutPropertyInfo.TYPE_BOOLEAN:
                            jos.write(unsafe.getBoolean(e, offset), order);
                            break;
                        case TarsStrutPropertyInfo.TYPE_BYTE:
                            jos.write(unsafe.getByte(e, offset), order);
                            break;
                        case TarsStrutPropertyInfo.TYPE_SHORT:
                            jos.write(unsafe.getShort(e, offset), order);
                            break;
                        case TarsStrutPropertyInfo.TYPE_FLOAT:
                            jos.write(unsafe.getFloat(e, offset), order);
                            break;
                        case TarsStrutPropertyInfo.TYPE_DOUBLE:
                            jos.write(unsafe.getDouble(e, offset), order);
                            break;
                        case TarsStrutPropertyInfo.TYPE_STRING: {
                            String s = (String) unsafe.getObject(e, offset);
                            if (s != null) {
                                jos.write(s, order);
                            } else if (p.isRequire()) {
                                throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                            }
                            break;
                        }
                        case TarsStrutPropertyInfo.TYPE_BYTES: {
                            byte[] b = (byte[]) unsafe.getObject(e, offset);
                            if (b != null) {
                                jos.write(b, order);
                            } else if (p.isRequire()) {
                                throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                            }
                            break;
                        }
                        case TarsStrutPropertyInfo.TYPE_LIST: {
                            Collection<?> col = (Collection<?>) unsafe.getObject(e, offset);
                            if (col != null) {
                                jos.write(col, order);
                            } else if (p.isRequire()) {
                                throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                            }
                            break;
                        }
                        case TarsStrutPropertyInfo.TYPE_MAP: {
                            Map<?, ?> map = (Map<?, ?>) unsafe.getObject(e, offset);
                            if (map != null) {
                                jos.write(map, order);
                            } else if (p.isRequire()) {
                                throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                            }
                            break;
                        }
                        case TarsStrutPropertyInfo.TYPE_TARS_STRUCT: {
                            TarsStructBase st = (TarsStructBase) unsafe.getObject(e, offset);
                            if (st != null) {
                                jos.write(st, order);
                            } else if (p.isRequire()) {
                                throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                            }
                            break;
                        }
                        case TarsStrutPropertyInfo.TYPE_EXT_STRUCT: {
                            Object st = unsafe.getObject(e, offset);
                            if (st != null) {
                                if (st instanceof TarsStructBase) {
                                    jos.write((TarsStructBase) st, order);
                                } else {
                                    write(st, order, jos);
                                }
                            } else if (p.isRequire()) {
                                throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                            }
                            break;
                        }
                        case TarsStrutPropertyInfo.TYPE_CHAR:
                            jos.write((int) unsafe.getChar(e, offset), order);
                            break;
                        default: {
                            Object value = unsafe.getObject(e, offset);
                            if (value != null) {
                                jos.write(value, order);
                            } else if (p.isRequire()) {
                                throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                            }
                            break;
                        }
                    }
                } else {
                    Object value;
                    try {
                        value = BeanAccessor.getBeanValue(e, p.getName());
                    } catch (Exception ex) {
                        throw new TarsEncodeException(ex.getLocalizedMessage());
                    }
                    if (value == null && p.isRequire()) {
                        throw new TarsEncodeException(p.getName() + " is require tag=" + order);
                    }
                    if (value != null) {
                        jos.write(value, order);
                    }
                }
            }
        }
        jos.writeHead(TarsStructBase.STRUCT_END, 0);
    }
}
