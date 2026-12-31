package com.wikantik.pressroom.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;

/**
 * The metrics jakemon scrapes (wiki: SimpleAgilityTelemetryContract, section
 * 1), asked for over HTTP from the real Boot application: served on the
 * management port, never on the public one, and carrying no label the plane
 * attaches itself.
 *
 * <p>Both ports are ephemeral so the test cannot collide with a dev server;
 * that production's management port is 8090 is asserted on the shipped
 * properties. The business tier is never bootstrapped, as in
 * {@code ContextRefreshDoesNotBootstrapTest}, so this also shows that a
 * scrape during startup is answered.
 */
class PrometheusEndpointTest {

    private static final String METRICS_PATH = "/actuator/prometheus";

    /** The labels the plane attaches; one of ours would become {@code exported_<name>}. */
    private static final Set<String> PLANE_LABELS = Set.of("service", "service_instance", "instance");

    private static final Pattern LABEL = Pattern.compile("[{,]([a-zA-Z_][a-zA-Z0-9_]*)=\"(?:[^\"\\\\]|\\\\.)*\"");

    /** See ContextRefreshDoesNotBootstrapTest: keeps the scan to production sources. */
    private static final TypeExcludeFilter EXCLUDE_TEST_CLASSES = new TypeExcludeFilter() {
        @Override
        public boolean match(MetadataReader metadataReader, MetadataReaderFactory factory) throws IOException {
            return metadataReader.getResource().getURL().toString().contains("/test-classes/");
        }
    };

    private static ConfigurableApplicationContext app;

    @BeforeAll
    static void start() {
        app = new SpringApplicationBuilder(PressroomApplication.class)
                .web(WebApplicationType.SERVLET)
                .initializers(ctx -> ctx.getBeanFactory()
                        .registerSingleton("excludeTestClasses", EXCLUDE_TEST_CLASSES))
                .run("--pressroom.lifecycle.enabled=false",
                        "--server.port=0",
                        "--management.server.port=0",
                        "--spring.main.banner-mode=off");
    }

    @AfterAll
    static void stop() {
        if (app != null) {
            app.close();
        }
    }

    private static HttpResponse<String> get(String portProperty, String path)
            throws IOException, InterruptedException {
        String port = app.getEnvironment().getProperty(portProperty);
        assertNotNull(port, portProperty + " is not set");
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    private static HttpResponse<String> onManagementPort(String path) throws IOException, InterruptedException {
        return get("local.management.port", path);
    }

    private static HttpResponse<String> onPublicPort(String path) throws IOException, InterruptedException {
        return get("local.server.port", path);
    }

    /** The scrape's sample lines, after a public request so that request metrics are among them. */
    private static List<String> samples() throws IOException, InterruptedException {
        onPublicPort("/robots.txt");
        HttpResponse<String> scrape = onManagementPort(METRICS_PATH);
        assertEquals(200, scrape.statusCode(), METRICS_PATH + " on the management port");
        return scrape.body().lines().filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
    }

    @Test
    void theManagementPortServesPrometheusText() throws Exception {
        HttpResponse<String> scrape = onManagementPort(METRICS_PATH);

        assertEquals(200, scrape.statusCode());
        assertTrue(scrape.headers().firstValue("Content-Type").orElse("").startsWith("text/plain"),
                "content type: " + scrape.headers().firstValue("Content-Type"));
        assertTrue(scrape.body().contains("jvm_memory_used_bytes{"), "no JVM metrics in the scrape");
    }

    @Test
    void healthIsStillServedBesideIt() throws Exception {
        assertEquals(200, onManagementPort("/actuator/health").statusCode());
    }

    @Test
    void theManagementPortExposesNothingElse() throws Exception {
        for (String endpoint : List.of("env", "beans", "configprops", "heapdump", "loggers", "metrics", "info")) {
            assertEquals(404, onManagementPort("/actuator/" + endpoint).statusCode(), endpoint);
        }
    }

    @Test
    void thePublicPortDoesNotServeMetrics() throws Exception {
        for (String path : List.of(METRICS_PATH, METRICS_PATH + "/", "/metrics", "/prometheus")) {
            HttpResponse<String> response = onPublicPort(path);
            assertNotEquals(200, response.statusCode(), path);
            assertFalse(response.body().contains("jvm_memory_used_bytes"), path + " leaked metrics");
        }
    }

    @Test
    void noSampleCarriesALabelThePlaneAttaches() throws Exception {
        Set<String> labels = new TreeSet<>();
        for (String sample : samples()) {
            Matcher matcher = LABEL.matcher(sample);
            while (matcher.find()) {
                labels.add(matcher.group(1));
            }
        }

        // "uri" shows request metrics were in the scrape and the pattern reads labels
        assertTrue(labels.contains("uri"), "no request metrics among " + labels);
        Set<String> clashes = new TreeSet<>(labels);
        clashes.retainAll(PLANE_LABELS);
        assertEquals(Set.of(), clashes);
    }

    /** Every series of our own, by name and labels: a new label or value is a decision, not a side effect. */
    @Test
    void ourOwnMetricsAreExactlyThese() throws Exception {
        List<String> ours = samples().stream().filter(sample -> sample.startsWith("pressroom_"))
                .map(sample -> sample.substring(0, sample.lastIndexOf(' '))).sorted().toList();

        assertEquals(List.of(
                "pressroom_build_info{version=\"" + McpServerConfig.pressroomVersion() + "\"}",
                "pressroom_render_cache_lookups_total{cache=\"feed\",result=\"hit\"}",
                "pressroom_render_cache_lookups_total{cache=\"feed\",result=\"miss\"}",
                "pressroom_render_cache_lookups_total{cache=\"page\",result=\"hit\"}",
                "pressroom_render_cache_lookups_total{cache=\"page\",result=\"miss\"}",
                "pressroom_render_cache_lookups_total{cache=\"site\",result=\"hit\"}",
                "pressroom_render_cache_lookups_total{cache=\"site\",result=\"miss\"}"), ours);
    }

    @Test
    void theShippedManagementPortIs8090() throws IOException {
        Properties shipped = new Properties();
        try (InputStream in = PrometheusEndpointTest.class.getResourceAsStream("/application.properties")) {
            assertNotNull(in, "application.properties must be on the test classpath");
            shipped.load(in);
        }
        assertEquals("8090", shipped.getProperty("management.server.port"));
    }

    @Test
    void caddyRoutesNothingToTheManagementPort() throws IOException {
        List<String> directives = Files.readAllLines(Path.of("../deploy/caddy/Caddyfile")).stream()
                .map(String::strip).filter(line -> !line.startsWith("#")).toList();

        assertTrue(directives.stream().anyMatch(line -> line.contains("app:8080")),
                "sanity: the Caddyfile no longer proxies to app:8080");
        assertEquals(List.of(), directives.stream().filter(line -> line.contains("8090")).toList());
    }
}
