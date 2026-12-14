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

package com.qq.tars.protocol.tars.support;

public class TarsStrutPropertyInfo {

    public static final byte TYPE_OBJECT = 0;
    public static final byte TYPE_BOOLEAN = 1;
    public static final byte TYPE_BYTE = 2;
    public static final byte TYPE_SHORT = 3;
    public static final byte TYPE_CHAR = 4;
    public static final byte TYPE_INT = 5;
    public static final byte TYPE_LONG = 6;
    public static final byte TYPE_FLOAT = 7;
    public static final byte TYPE_DOUBLE = 8;
    public static final byte TYPE_STRING = 9;
    public static final byte TYPE_BYTES = 10;
    public static final byte TYPE_LIST = 11;
    public static final byte TYPE_MAP = 12;
    public static final byte TYPE_TARS_STRUCT = 13;
    public static final byte TYPE_EXT_STRUCT = 14;

    private boolean isRequire;
    private int order;
    private Object defaultValue;
    private String name;
    private Object stamp;
    private String comment;
    private long fieldOffset = -1L;
    private byte typeCode = TYPE_OBJECT;

    public long getFieldOffset() {
        return fieldOffset;
    }

    public void setFieldOffset(long fieldOffset) {
        this.fieldOffset = fieldOffset;
    }

    public byte getTypeCode() {
        return typeCode;
    }

    public void setTypeCode(byte typeCode) {
        this.typeCode = typeCode;
    }

    public boolean isRequire() {
        return isRequire;
    }

    public void setRequire(boolean isRequire) {
        this.isRequire = isRequire;
    }

    public int getOrder() {
        return order;
    }

    public void setOrder(int order) {
        this.order = order;
    }

    public Object getDefaultValue() {
        return defaultValue;
    }

    public void setDefaultValue(Object defaultValue) {
        this.defaultValue = defaultValue;
    }

    public Object getStamp() {
        return stamp;
    }

    public void setStamp(Object stamp) {
        this.stamp = stamp;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }
}
