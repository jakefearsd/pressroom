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
package com.wikantik.pressroom.ui.restapi.v1;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import com.sun.net.httpserver.HttpServer;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.fetch.LocalFetchers;
import com.wikantik.pressroom.business.fetch.RemoteImageFetcher;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Sites phase 4 ("documents"), its acceptance criteria end to end, against the real database: a
 * file reaches the weblog the way an agent sends it (REST {@code POST .../media/imports} of a URL
 * served by a local HTTP server, fetched by the real {@link RemoteImageFetcher} and stored by the
 * upload rules), and the text is rendered by the shared pipeline (shortcodes, Markdown, then
 * {@code HTMLSanitizer}) exactly as a page or post is.
 *
 * <ol>
 * <li><b>AC1</b> {@code [file id=]}: a PDF renders a card with its type icon, the label "PDF", its
 * size and its title; a non-PDF its own type icon; a private or another weblog's id nothing
 * ({@link #ac1PdfAndOtherTypesRenderCardsAndPrivateOrForeignRenderNothing}). <b>Knowingly unmet:
 * the first-page thumbnail.</b> The PDF renderer is parked pending Jake's decision (an in-process
 * renderer could not be bounded; a memory-capped child process is the recommended route), so
 * nothing writes a {@code _pv} preview and every PDF card shows its icon. The card's preview branch
 * stays covered by {@code FileShortcodeTest} with a stored preview.</li>
 * <li><b>AC2</b> (a malformed, encrypted, oversized or slow PDF stores normally and shows its icon,
 * with a WARN naming the file): <b>knowingly unmet</b> for the same reason. With no renderer there
 * is nothing to fail: every PDF stores and serves normally and shows its icon (AC1), but no WARN is
 * written, since nothing tries to render it.</li>
 * <li><b>AC3</b> the media chooser inserts {@code [file id=".."]} for a file that is not an image:
 * pinned in the React suite, not here: {@code mediaInsert.test.ts} (the one mapping),
 * {@code editorSurface.test.tsx} and {@code entryEditor.test.tsx} (the chooser in the editor, and
 * "new entry from media"), {@code pageEditor.test.tsx} (the page editor), {@code
 * blockForms.test.tsx} (the Insert form's file field), and in a browser by {@code FileBlockIT}.</li>
 * <li><b>AC4</b> {@code [hero action="Download résumé" file=".."]} renders a button linking to
 * the file, through the expander and the sanitizer ({@link #ac4HeroButtonLinksTheFile}).</li>
 * <li><b>AC5</b> a PDF imported by URL is stored, and its id works in {@code [file]}
 * ({@link #ac5APdfImportedByUrlIsStoredAndItsIdWorksInFile}). The MCP {@code media import}
 * action is this same route ({@code McpMediaImportTest} pins the tool-to-route step).</li>
 * </ol>
 */
class DocumentsAcceptanceTest {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private HttpServer server;
    private RemoteImageFetcher fetcher;
    private User user;
    private Weblog weblog;
    private Weblog other;
    private String uploadsWere;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        uploadsWere = TestUtils.weblogger().getPropertiesManager().getProperties().get("uploads.enabled").getValue();
        TestUtils.setRuntimeProperty("uploads.enabled", "true");
        user = TestUtils.setupUser("documentsAcceptanceUser");
        weblog = TestUtils.setupWeblog("documentsAcceptanceBlog", user);
        other = TestUtils.setupWeblog("documentsAcceptanceOther", user);
        TestUtils.endSession(true);

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serve("/files/Annual_Report-2024.pdf", "application/pdf", pdf(3 * 1024, 'a'));
        serve("/files/private.pdf", "application/pdf", pdf(2048, 'b'));
        serve("/files/foreign.pdf", "application/pdf", pdf(2048, 'c'));
        serve("/files/budget.xlsx", XLSX, "PK not really a spreadsheet".getBytes(StandardCharsets.US_ASCII));
        server.start();
        fetcher = LocalFetchers.anyAddress();
    }

    @AfterEach
    void tearDown() throws Exception {
        fetcher.close();
        server.stop(0);
        TestUtils.endSession(true);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownWeblog(other.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.setRuntimeProperty("uploads.enabled", uploadsWere);
    }

    /** A PDF-shaped body of exactly {@code size} bytes, distinct per {@code fill}. */
    private static byte[] pdf(int size, char fill) {
        byte[] body = new byte[size];
        Arrays.fill(body, (byte) fill);
        byte[] header = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, body, 0, header.length);
        return body;
    }

    private void serve(String path, String contentType, byte[] body) {
        server.createContext(path, exchange -> {
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    /** {@code POST /v1/weblogs/{handle}/media/imports}, as the API and the MCP tool send it. */
    private MockHttpServletResponse importByUrl(Weblog into, String json) throws Exception {
        MediaApi api = new MediaApi();
        api.weblogger = TestUtils.weblogger();
        api.imageFetcher = fetcher;
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new ApiExceptionHandler()).build();
        MockHttpServletResponse response = mvc.perform(post("/v1/weblogs/{handle}/media/imports", into.getHandle())
                .requestAttr("actionWeblog", TestUtils.getManagedWebsite(into))
                .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
        TestUtils.endSession(true);
        return response;
    }

    /** Imports {@code path} into {@code into}'s default folder (or {@code directoryId}); the new id. */
    private String imported(Weblog into, String path, String directoryId) throws Exception {
        String json = "{\"url\":\"" + url(path) + "\""
                + (directoryId == null ? "" : ",\"directoryId\":\"" + directoryId + "\"") + "}";
        MockHttpServletResponse response = importByUrl(into, json);
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return new ObjectMapper().readTree(response.getContentAsString()).get("id").asString();
    }

    /** The text as a reader of {@code weblog} gets it: the shared pipeline, sanitizer last. */
    private String rendered(String text) throws Exception {
        WeblogEntry entry = new WeblogEntry();
        entry.setWebsite(TestUtils.getManagedWebsite(weblog));
        String html = TestUtils.weblogger().getEntryRenderer().render(entry, text);
        TestUtils.endSession(true);
        return html;
    }

    @Test
    void ac5APdfImportedByUrlIsStoredAndItsIdWorksInFile() throws Exception {
        MockHttpServletResponse response = importByUrl(weblog,
                "{\"url\":\"" + url("/files/Annual_Report-2024.pdf") + "\"}");

        assertEquals(201, response.getStatus(), response.getContentAsString());
        JsonNode view = new ObjectMapper().readTree(response.getContentAsString());
        String id = view.get("id").asString();
        assertEquals("Annual_Report-2024.pdf", view.get("name").asString());
        assertEquals("application/pdf", view.get("contentType").asString());
        assertNotNull(response.getHeader("Location"));
        MediaFile stored = TestUtils.weblogger().getMediaFileManager().getMediaFile(id);
        assertEquals(3 * 1024, stored.getLength());
        assertEquals(weblog.getId(), stored.getDirectory().getWeblog().getId());

        String html = rendered("[file id=\"" + id + "\"]");
        assertTrue(html.contains("<div class=\"pb-file pb-file-pdf\">"), html);
        assertTrue(html.contains("/mediaresource/" + id + "\">Annual Report 2024</a>"), html);
    }

    @Test
    void ac1PdfAndOtherTypesRenderCardsAndPrivateOrForeignRenderNothing() throws Exception {
        String pdf = imported(weblog, "/files/Annual_Report-2024.pdf", null);
        String budget = imported(weblog, "/files/budget.xlsx", null);
        MediaFileManager mfm = TestUtils.weblogger().getMediaFileManager();
        MediaFileDirectory hidden = mfm.createMediaFileDirectory(TestUtils.getManagedWebsite(weblog), "hidden");
        hidden.setPrivate(true);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        String privatePdf = imported(weblog, "/files/private.pdf", hidden.getId());
        String foreignPdf = imported(other, "/files/foreign.pdf", null);

        String card = rendered("[file id=\"" + pdf + "\" title=\"Annual report\"]");
        assertTrue(card.contains("<div class=\"pb-file pb-file-pdf\">"), card);
        // the type icon: no preview exists, since nothing renders one in this release
        assertTrue(card.contains("<div class=\"pb-file-thumb\"><span class=\"pb-icon pb-icon-file-text\"></span></div>"),
                card);
        assertFalse(card.contains("<img"), card);
        assertTrue(card.contains("<span class=\"pb-file-type\">PDF</span>"), card);
        assertTrue(card.contains("<span class=\"pb-file-size\">3 KB</span>"), card);
        assertTrue(card.contains("/mediaresource/" + pdf + "\">Annual report</a></h3>"), card);
        assertEquals(1, card.split("<a ", -1).length - 1, "the title is the card's only link: " + card);

        String sheet = rendered("[file id=\"" + budget + "\"]");
        assertTrue(sheet.contains("<div class=\"pb-file pb-file-spreadsheet\">"), sheet);
        assertTrue(sheet.contains("<div class=\"pb-file-thumb\"><span class=\"pb-icon pb-icon-chart-bar\"></span></div>"),
                sheet);
        assertTrue(sheet.contains("<span class=\"pb-file-type\">Spreadsheet</span>"), sheet);
        assertTrue(sheet.contains(">budget</a></h3>"), "no title: the file name as words: " + sheet);

        assertEquals("", rendered("[file id=\"" + privatePdf + "\"]").strip(), "a private file renders nothing");
        assertEquals("", rendered("[file id=\"" + foreignPdf + "\"]").strip(), "another weblog's file renders nothing");
    }

    @Test
    void ac4HeroButtonLinksTheFile() throws Exception {
        String pdf = imported(weblog, "/files/Annual_Report-2024.pdf", null);

        String html = rendered("[hero action=\"Download résumé\" file=\"" + pdf + "\"]\nHire me.\n[/hero]");

        assertTrue(html.contains("<div class=\"pb-hero-actions\"><a class=\"pb-button\" href=\""), html);
        assertTrue(html.contains("/mediaresource/" + pdf + "\">Download résumé</a></div>"), html);
        assertTrue(html.contains("<p>Hire me.</p>"), html);
    }
}
