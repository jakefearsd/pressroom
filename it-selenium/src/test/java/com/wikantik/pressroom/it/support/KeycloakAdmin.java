/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */

package com.wikantik.pressroom.it.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The run's Keycloak as its administrator, over the admin REST API: what a test needs to change or see there. */
public final class KeycloakAdmin {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    static final KeycloakAdmin INSTANCE = new KeycloakAdmin();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    private KeycloakAdmin() {
    }

    /** The realm's address, which is also its issuer. */
    public static String realmUrl(String realm) {
        return System.getProperty("it.kc.url") + "/realms/" + realm;
    }

    /** Gives a person another email address, as they might at Google. */
    public void changeEmail(String realm, String userName, String email) throws IOException, InterruptedException {
        String user = "/users/" + userId(realm, userName);
        JsonNode person = JSON.readTree(call("GET", realm, user, null));
        call("PUT", realm, user, JSON.writeValueAsString(
                ((ObjectNode) person).put("email", email)));
    }

    /** The lifetime of the realm's tokens, in seconds. */
    public int tokenLifetime(String realm) throws IOException, InterruptedException {
        return JSON.readTree(call("GET", realm, "", null)).get("accessTokenLifespan").asInt();
    }

    /** Sets {@link #tokenLifetime}. The caller puts back what it found. */
    public void setTokenLifetime(String realm, int seconds) throws IOException, InterruptedException {
        call("PUT", realm, "", JSON.writeValueAsString(Map.of("accessTokenLifespan", seconds)));
    }

    /** How many sessions the person has open in the realm, in any browser. */
    public int sessions(String realm, String userName) throws IOException, InterruptedException {
        return JSON.readTree(call("GET", realm, "/users/" + userId(realm, userName) + "/sessions", null)).size();
    }

    private String userId(String realm, String userName) throws IOException, InterruptedException {
        JsonNode found = JSON.readTree(call("GET", realm, "/users?exact=true&username=" + userName, null));
        assertEquals(1, found.size(), userName + " in " + realm + ": " + found);
        return found.get(0).get("id").asString();
    }

    private String call(String method, String realm, String path, String body) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                        URI.create(System.getProperty("it.kc.url") + "/admin/realms/" + realm + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token())
                .header("Content-Type", "application/json")
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(response.statusCode() / 100 == 2, method + " " + realm + path + ": " + response.statusCode() + " " + response.body());
        return response.body();
    }

    /** A token for each call: it lives for a minute only. */
    private String token() throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                        URI.create(realmUrl("master") + "/protocol/openid-connect/token"))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString("grant_type=password&client_id=admin-cli&username="
                        + System.getProperty("it.kc.admin") + "&password=" + System.getProperty("it.kc.admin-password")))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return JSON.readTree(response.body()).get("access_token").asString();
    }
}
