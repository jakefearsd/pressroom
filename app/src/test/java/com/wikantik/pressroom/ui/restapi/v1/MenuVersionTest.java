package com.wikantik.pressroom.ui.restapi.v1;

import java.nio.charset.StandardCharsets;
import com.wikantik.pressroom.pojos.ApiToken;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The menu's {@code version} and the PUT's {@code expectedVersion} (admin UI robustness wave, 3.3). */
class MenuVersionTest {

    private static final String OWN = "/v1/weblogs/own/menu";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String POSTS = "{\"items\": [{\"kind\": \"POSTS\"}]";
    private static final String URLS = "{\"items\": [{\"label\": \"Shop\", \"kind\": \"URL\", "
            + "\"url\": \"https://shop.example.com/\"}]";

    private static MenuApiDispatch site;

    @BeforeAll
    static void setUpSite() {
        site = new MenuApiDispatch();
    }

    @AfterAll
    static void tearDownSite() {
        site.close();
    }

    @BeforeEach
    void resetSite() throws Exception {
        site.reset();
        site.signIn("owen", null, ApiToken.Role.ADMIN);
    }

    private static JsonNode body(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String version() throws Exception {
        return body(site.send("GET", OWN, null)).path("version").asString();
    }

    @Test
    void theMenuCarriesAVersionThatFollowsItsItems() throws Exception {
        String empty = version();
        assertTrue(empty.matches("[0-9a-f]{64}"), empty);
        assertEquals(200, site.send("PUT", OWN, POSTS + "}").getResponse().getStatus());
        assertNotEquals(empty, version());
    }

    @Test
    void aMatchingExpectedVersionSaves() throws Exception {
        MvcResult put = site.send("PUT", OWN, POSTS + ", \"expectedVersion\": \"" + version() + "\"}");

        assertEquals(200, put.getResponse().getStatus(), put.getResponse().getContentAsString());
        assertEquals(version(), body(put).path("version").asString(), "the PUT answers the new version");
        assertEquals(1, body(site.send("GET", OWN, null)).path("items").size());
    }

    @Test
    void aStaleExpectedVersionIs409AndStoresNothing() throws Exception {
        String stale = version();
        assertEquals(200, site.send("PUT", OWN, POSTS + "}").getResponse().getStatus());
        String current = version();

        MvcResult put = site.send("PUT", OWN, URLS + ", \"expectedVersion\": \"" + stale + "\"}");

        assertEquals(409, put.getResponse().getStatus());
        assertEquals("menu.changed", body(put).path("code").asString());
        assertEquals(current, body(put).path("currentVersion").asString());
        assertEquals("POSTS", body(site.send("GET", OWN, null)).path("items").get(0).path("kind").asString());
    }

    @Test
    void anOmittedExpectedVersionSavesAsBefore() throws Exception {
        assertEquals(200, site.send("PUT", OWN, POSTS + "}").getResponse().getStatus());
        assertEquals(200, site.send("PUT", OWN, URLS + "}").getResponse().getStatus());
        assertEquals("URL", body(site.send("GET", OWN, null)).path("items").get(0).path("kind").asString());
    }
}
