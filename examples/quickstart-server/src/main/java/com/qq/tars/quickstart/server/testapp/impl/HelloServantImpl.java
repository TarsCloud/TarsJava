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
package com.qq.tars.quickstart.server.testapp.impl;

import com.qq.tars.common.support.Holder;
import com.qq.tars.quickstart.server.testapp.HelloServant;
import com.qq.tars.quickstart.server.testapp.TestInfo;
import com.qq.tars.quickstart.server.testapp.TestInfoEx;

import java.util.Collections;

public class HelloServantImpl implements HelloServant {

    @Override
    public String hello(int no, String name) {
        return String.format("hello no=%s, name=%s, time=%s", no, name, System.currentTimeMillis());
    }

    @Override
    public int helloJson(TestInfo tie, Holder<TestInfoEx> otie) {
        TestInfoEx ex = new TestInfoEx();
        ex.setBi(tie);
        ex.setVbi(tie != null ? Collections.singletonList(tie) : Collections.emptyList());
        ex.setMbi(tie != null ? Collections.singletonMap("item", tie) : Collections.emptyMap());
        otie.setValue(ex);
        return 0;
    }
}
