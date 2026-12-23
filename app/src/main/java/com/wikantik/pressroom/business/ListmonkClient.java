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
package com.wikantik.pressroom.business;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.business.newsletter.NewsletterEmail;
import com.wikantik.pressroom.config.WebloggerConfig;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The only outbound HTTP in the audience wave, and it points at deployer
 * configuration, never at author or reader input: the Listmonk base URL
 * comes from pressroom.properties, and the request bodies carry an email (or a
 * blog entry an editor has already chosen to send) plus a list uuid that has
 * already been matched against a weblog's configured list. There is nothing
 * here a reader can aim at an internal address.
 *
 * <p><b>Two credential tiers.</b> {@code subscribe} uses Listmonk's public
 * subscription endpoint and needs no credentials. {@code createCampaign} and {@code startCampaign} use
 * the admin API (creating and starting a campaign is a privileged action,
 * unlike a reader opting themselves in) and requires
 * {@code newsletter.listmonk.apiuser}/{@code apitoken}, checked separately by
 * {@link #isCampaignConfigured()} -- a deploy can have the public subscribe
 * form working while "Send as newsletter" stays disabled for want of an API
 * user.
 */
public class ListmonkClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Listmonk 7's answer (campaigns.cantUpdate, English) to changing a campaign that was started. */
    private static final String STARTED = "Cannot update a running or a finished campaign";

    private final String baseUrl;
    private final String apiUser;
    private final String apiToken;
    private final HttpClient http;

    public ListmonkClient(String baseUrl, HttpClient http) {
        this(baseUrl, null, null, http);
    }

    public ListmonkClient(String baseUrl, String apiUser, String apiToken, HttpClient http) {
        this.baseUrl = normalise(baseUrl);
        this.apiUser = StringUtils.trimToNull(apiUser);
        this.apiToken = StringUtils.trimToNull(apiToken);
        this.http = http;
    }

    /** The base URL as it is used: trimmed, no trailing slash, null when blank. */
    private static String normalise(String baseUrl) {
        return StringUtils.stripEnd(StringUtils.trimToNull(baseUrl), "/");
    }

    public static ListmonkClient fromConfig() {
        return new ListmonkClient(
                WebloggerConfig.getProperty("newsletter.listmonk.baseurl"),
                WebloggerConfig.getProperty("newsletter.listmonk.apiuser"),
                WebloggerConfig.getProperty("newsletter.listmonk.apitoken"),
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
    }

    /**
     * Whether this base URL names a newsletter service: the same reading the
     * constructor gives it, without building a client (an HttpClient is not
     * free). {@link #isUnconfigured()} is its negation for a built client.
     */
    public static boolean isBaseUrlConfigured(String baseUrl) {
        return normalise(baseUrl) != null;
    }

    /** Whether this site has a newsletter service configured at all. A startup property. */
    public static boolean isSiteConfigured() {
        return isBaseUrlConfigured(WebloggerConfig.getProperty("newsletter.listmonk.baseurl"));
    }

    public boolean isUnconfigured() {
        return baseUrl == null;
    }

    /**
     * Whether the admin-API credentials {@link #createCampaign} needs are
     * present, on top of the base URL {@link #isUnconfigured()} already
     * checks.
     */
    public boolean isCampaignConfigured() {
        return baseUrl != null && apiUser != null && apiToken != null;
    }

    /** Forwards a subscription; returns Listmonk's status code (200, 409, ...). */
    public int subscribe(String email, String listUuid) throws IOException {
        String body = "{\"email\":" + jsonString(email)
                + ",\"list_uuids\":[" + jsonString(listUuid) + "]}";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/public/subscription"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted forwarding subscription", ex);
        }
    }

    /**
     * Creates a campaign for {@code listUuid} and returns its id. Listmonk never sends on creation alone:
     * {@link #startCampaign} does that. A failure names the step, so the author reading the error knows which
     * leg to look into.
     */
    public long createCampaign(String listUuid, NewsletterEmail email) throws IOException {
        HttpRequest request = campaignRequest("/api/campaigns", "POST", listUuid, email);
        String step = "creating the newsletter campaign";
        JsonNode id = readJson(accepted(send(request, step), step).body(), step).path("data").path("id");
        if (!id.isIntegralNumber()) {
            throw new IOException("Listmonk sent no campaign id while " + step);
        }
        return id.asLong();
    }

    /**
     * Gives a campaign that has not been started this list and content.
     *
     * @return false when Listmonk says the campaign was started. Only its own words count: a 400 for any other
     *         reason, or words it no longer uses, is a failure, never taken for "it went"
     */
    public boolean updateCampaign(long campaignId, String listUuid, NewsletterEmail email) throws IOException {
        String step = "updating the newsletter campaign";
        HttpResponse<String> response =
                send(campaignRequest("/api/campaigns/" + campaignId, "PUT", listUuid, email), step);
        if (response.statusCode() == HttpURLConnection.HTTP_BAD_REQUEST && response.body().contains(STARTED)) {
            return false;
        }
        accepted(response, step);
        return true;
    }

    private HttpRequest campaignRequest(String path, String method, String listUuid, NewsletterEmail email)
            throws IOException {
        ObjectNode body = JSON.createObjectNode();
        body.put("name", email.subject());
        body.put("subject", email.subject());
        body.putArray("lists").add(resolveListId(listUuid));
        body.put("type", "regular");
        body.put("content_type", "html");
        body.put("body", email.html());
        body.put("altbody", email.text());
        if (email.replyTo() != null) {
            body.putArray("headers").addObject().put("Reply-To", email.replyTo());
        }
        return jsonRequest(path, method, body);
    }

    /** Starts a campaign sending. Listmonk starts a campaign only once; after a failure it may have started. */
    public void startCampaign(long campaignId) throws IOException {
        String step = "starting the newsletter campaign";
        accepted(send(jsonRequest("/api/campaigns/" + campaignId + "/status", "PUT",
                JSON.createObjectNode().put("status", "running")), step), step);
    }

    private HttpRequest jsonRequest(String path, String method, ObjectNode body) {
        return authedRequest(path).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
    }

    private int resolveListId(String listUuid) throws IOException {
        HttpRequest request = authedRequest("/api/lists?per_page=all").GET().build();
        String step = "looking up the newsletter list";
        JsonNode results = readJson(accepted(send(request, step), step).body(), step)
                .path("data").path("results");
        for (JsonNode list : results) {
            if (listUuid.equals(list.path("uuid").asString())) {
                return list.path("id").asInt();
            }
        }
        throw new IOException("Listmonk has no list matching uuid " + listUuid);
    }

    private HttpRequest.Builder authedRequest(String path) {
        String credentials = apiUser + ":" + apiToken;
        String encoded = Base64.getEncoder()
                .encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
        return HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Basic " + encoded);
    }

    private HttpResponse<String> send(HttpRequest request, String step) throws IOException {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while " + step, ex);
        }
    }

    /** The response, or an exception naming {@code step} on a non-2xx status. */
    private static HttpResponse<String> accepted(HttpResponse<String> response, String step) throws IOException {
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Listmonk error while " + step + ": HTTP " + response.statusCode());
        }
        return response;
    }

    /** Parses a response body as JSON, wrapping a malformed body into an {@code IOException} naming {@code step}. */
    private static JsonNode readJson(String body, String step) throws IOException {
        try {
            return JSON.readTree(body);
        } catch (RuntimeException ex) {
            throw new IOException("Listmonk sent an unparseable response while " + step, ex);
        }
    }

    private static String jsonString(String value) {
        return JSON.writeValueAsString(value);
    }
}
