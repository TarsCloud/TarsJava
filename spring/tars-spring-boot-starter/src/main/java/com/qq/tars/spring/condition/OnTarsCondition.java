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
package com.qq.tars.spring.condition;

import com.qq.tars.server.config.ConfigurationManager;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

/**
 * Condition matching whether the application is running with an external Tars {@code server.conf}
 * ({@code -Dconfig=...}, {@code --config=...}, or {@code tars.config-file}).
 */
public class OnTarsCondition extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String config = context.getEnvironment().getProperty("config");
        if (!StringUtils.hasText(config)) {
            config = context.getEnvironment().getProperty("tars.config-file");
        }
        if (!StringUtils.hasText(config)) {
            config = System.getProperty("config");
        }
        boolean hasConfigProperty = StringUtils.hasText(config);
        boolean isTars = hasConfigProperty || ConfigurationManager.getInstance().getServerConfig() != null;

        if (metadata.isAnnotated(ConditionalOnTars.class.getName())) {
            if (isTars) {
                return ConditionOutcome.match("Tars configuration detected");
            }
            return ConditionOutcome.noMatch("No Tars server.conf or ConfigurationManager ServerConfig present");
        }
        if (!isTars) {
            return ConditionOutcome.match("Running in non-Tars environment");
        }
        return ConditionOutcome.noMatch("Tars configuration is active");
    }
}
