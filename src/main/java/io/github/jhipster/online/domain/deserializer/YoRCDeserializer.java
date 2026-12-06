/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 *
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.jhipster.online.domain.deserializer;

import io.github.jhipster.online.domain.YoRC;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.node.ArrayNode;

public class YoRCDeserializer extends StdDeserializer<YoRC> {

    public YoRCDeserializer() {
        super(YoRC.class);
    }

    @Override
    public YoRC deserialize(JsonParser jp, DeserializationContext ctxt) {
        YoRC result = new YoRC();
        JsonNode node = ctxt.readTree(jp);

        String serverPort = getDefaultIfNull(node.get("serverPort"), "8080");
        String authenticationType = getDefaultIfNull(node.get("authenticationType"), "");
        String cacheProvider = getDefaultIfNull(node.get("cacheProvider"), "no");
        boolean enableHibernateCache = getDefaultIfNull(node.get("enableHibernateCache"), false);
        boolean webSocket = getDefaultIfNull(node.get("websocket"), false);
        String databaseType = getDefaultIfNull(node.get("databaseType"), "");
        String devDatabaseType = getDefaultIfNull(node.get("devDatabaseType"), "");
        String prodDatabaseType = getDefaultIfNull(node.get("prodDatabaseType"), "");
        boolean searchEngine = getDefaultIfNull(node.get("searchEngine"), false);
        boolean messageBroker = getDefaultIfNull(node.get("messageBroker"), false);
        boolean serviceDiscoveryType = getDefaultIfNull(node.get("serviceDiscoveryType"), false);
        String buildTool = getDefaultIfNull(node.get("buildTool"), "");
        boolean enableSwaggerCodegen = getDefaultIfNull(node.get("enableSwaggerCodegen"), false);
        String clientFramework = getDefaultIfNull(node.get("clientFramework"), "none");
        boolean useSass = getDefaultIfNull(node.get("useSass"), false);
        String clientPackageManager = getDefaultIfNull(node.get("clientPackageManager"), "");
        String applicationType = getDefaultIfNull(node.get("applicationType"), "");
        boolean enableTranslation = getDefaultIfNull(node.get("enableTranslation"), false);
        String nativeLanguage = getDefaultIfNull(node.get("nativeLanguage"), "");
        Instant creationDate = getCreationDate(node.get("creationTimestamp"));

        boolean hasProtractor = false;
        boolean hasGatling = false;
        boolean hasCucumber = false;

        if (node.get("testFrameworks") != null) {
            ArrayNode testFrameworks = (ArrayNode) node.get("testFrameworks");
            for (JsonNode testFramework : testFrameworks) {
                switch (testFramework.asString("").toLowerCase()) {
                    case "protractor":
                        hasProtractor = true;
                        break;
                    case "gatling":
                        hasGatling = true;
                        break;
                    case "cucumber":
                        hasCucumber = true;
                        break;
                    default:
                    // No action necessary as all possible cases are handled above
                }
            }
        }

        Set<String> languages = getLanguagesFromArrayNode((ArrayNode) node.get("languages"));

        return result
            .serverPort(serverPort)
            .authenticationType(authenticationType)
            .cacheProvider(cacheProvider)
            .enableHibernateCache(enableHibernateCache)
            .websocket(webSocket)
            .databaseType(databaseType)
            .devDatabaseType(devDatabaseType)
            .prodDatabaseType(prodDatabaseType)
            .searchEngine(searchEngine)
            .messageBroker(messageBroker)
            .serviceDiscoveryType(serviceDiscoveryType)
            .buildTool(buildTool)
            .enableSwaggerCodegen(enableSwaggerCodegen)
            .clientFramework(clientFramework)
            .useSass(useSass)
            .clientPackageManager(clientPackageManager)
            .applicationType(applicationType)
            .enableTranslation(enableTranslation)
            .nativeLanguage(nativeLanguage)
            .hasProtractor(hasProtractor)
            .hasGatling(hasGatling)
            .hasCucumber(hasCucumber)
            .selectedLanguages(languages)
            .creationDate(creationDate);
    }

    private Instant getCreationDate(JsonNode node) {
        if (node == null) {
            return Instant.now();
        }

        return Instant.ofEpochMilli(node.asLong(0L));
    }

    private String getDefaultIfNull(JsonNode node, String defaultValue) {
        return node == null ? defaultValue : node.asString("");
    }

    private boolean getDefaultIfNull(JsonNode node, boolean defaultValue) {
        return node == null ? defaultValue : node.asBoolean(false);
    }

    private Set<String> getLanguagesFromArrayNode(ArrayNode languagesNode) {
        Set<String> result = new HashSet<>();
        if (languagesNode != null) {
            languagesNode.forEach(e -> result.add(e.asString("")));
        }
        return result;
    }
}
