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

import com.qq.tars.common.util.CommonUtils;

import java.lang.invoke.MethodHandle;
import java.util.List;

public class TarsStructInfo {

    private List<TarsStrutPropertyInfo> propertyList;
    private TarsStrutPropertyInfo[] properties;
    private String comment;
    private Class<?> structClass;
    private MethodHandle constructor;

    public List<TarsStrutPropertyInfo> getPropertyList() {
        return propertyList;
    }

    public TarsStrutPropertyInfo[] getProperties() {
        return properties;
    }

    public void setPropertyList(List<TarsStrutPropertyInfo> propertyList) {
        this.propertyList = propertyList;
        this.properties = (propertyList == null || propertyList.isEmpty())
                ? null
                : propertyList.toArray(new TarsStrutPropertyInfo[0]);
    }

    public void setConstructor(Class<?> structClass, MethodHandle constructor) {
        this.structClass = structClass;
        this.constructor = constructor;
    }

    public Object newInstance() {
        MethodHandle ctor = this.constructor;
        if (ctor != null) {
            try {
                return ctor.invokeExact();
            } catch (Throwable e) {
                throw new RuntimeException(
                        "instance Class: " + (structClass != null ? structClass.getName() : "unknown") + " with ex: " + e.getMessage(), e);
            }
        }
        return CommonUtils.newInstance(structClass);
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }
}
