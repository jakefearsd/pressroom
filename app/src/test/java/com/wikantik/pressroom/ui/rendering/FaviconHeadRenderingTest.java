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
package com.wikantik.pressroom.ui.rendering;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import com.wikantik.pressroom.util.PressroomMessages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The favicon in the head of every theme (per-site favicon, task 4).
 *
 * <p>{@link #unsetFaviconRendersTheTodayTagOnEveryHead} is a characterisation
 * test: it was written before any template changed and passes against the
 * old, hard-coded tag. It pins that a blog that names no favicon renders the
 * same platform tag as before, on every page type of every bundled theme
 * and on the shared fallback page template.
 */
class FaviconHeadRenderingTest {

    static final String PLATFORM_TAG =
            "<link href=\"http://localhost:8080/pressroom/favicon.svg\" rel=\"icon\" type=\"image/svg+xml\" />";

    private final SiteChromeFixture fixture = new SiteChromeFixture("favhead");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void unsetFaviconRendersTheTodayTagOnEveryHead() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog blog = fixture.blog("favunset" + theme, theme, false);
            for (PageType type : PageType.values()) {
                countTag(failures, theme + " " + type, fixture.render(blog, type), PLATFORM_TAG);
            }
        }
        Weblog custom = fixture.blog("favunsetcustom", WeblogTheme.CUSTOM, false);
        countTag(failures, "the fallback page template", fixture.render(custom, PageType.PAGE), PLATFORM_TAG);
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }


    /** AC: a public SVG of the blog is the favicon, from the blog's media address, typed as SVG. */
    @Test
    void aPublicSvgFaviconUsesTheBlogImageWithSvgType() throws Exception {
        Weblog blog = fixture.blog("favsvg", "journal", false);
        String id = media(blog, "icon.svg", "image/svg+xml", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8), null);
        setFavicon(blog, id);

        for (PageType type : PageType.values()) {
            String body = fixture.render(blog, type);
            String tag = iconTag(body);
            assertTrue(tag.contains("href=\"http://localhost:8080/pressroom/favsvg/mediaresource/" + id + "\""),
                    type + ": " + tag);
            assertTrue(tag.contains("type=\"image/svg+xml\""), type + ": " + tag);
            assertFalse(body.contains("/favicon.svg"), type + ": no platform favicon left");
        }
    }

    @Test
    void aPublicPngFaviconDeclaresImagePng() throws Exception {
        Weblog blog = fixture.blog("favpng", "journal", false);
        setFavicon(blog, media(blog, "icon.png", "image/png", png(), null));

        String tag = iconTag(fixture.render(blog, PageType.FRONT_DOOR));

        assertTrue(tag.contains("type=\"image/png\""), tag);
        assertFalse(tag.contains("image/svg+xml"), tag);
    }

    @Test
    void aContentTypeOutsideTheClosedSetDeclaresNoType() throws Exception {
        Weblog blog = fixture.blog("favodd", "journal", false);
        String id = media(blog, "icon.png", "image/x-weird\" onload=\"x", png(), null);
        setFavicon(blog, id);

        String tag = iconTag(fixture.render(blog, PageType.FRONT_DOOR));

        assertTrue(tag.contains("/favodd/mediaresource/" + id + "\""), tag);
        assertFalse(tag.contains("type="), tag);
        assertFalse(tag.contains("onload"), tag);
    }

    @Test
    void everyTypeOfTheClosedSetIsDeclaredAsStored() throws Exception {
        Weblog blog = fixture.blog("favset", "journal", false);
        List<String> failures = new ArrayList<>();
        for (String type : List.of("image/png", "image/svg+xml", "image/x-icon", "image/vnd.microsoft.icon",
                "image/gif", "image/jpeg", "image/webp", "image/avif")) {
            setFavicon(blog, media(blog, "f" + failures.size() + type.length() + ".png", type, png(), null));
            if (!iconTag(fixture.render(blog, PageType.FRONT_DOOR)).contains("type=\"" + type + "\"")) {
                failures.add(type);
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void aDeletedPrivateForeignOrNonImageFaviconFallsBackToThePlatformTag() throws Exception {
        Weblog blog = fixture.blog("favbad", "journal", false);
        Weblog other = fixture.blog("favbadother", "journal", false);
        MediaFileManager mediaManager = TestUtils.weblogger().getMediaFileManager();
        String foreign = media(other, "foreign.png", "image/png", png(), null);
        String hidden = media(blog, "hidden.png", "image/png", png(), "secret");
        String doomed = media(blog, "doomed.png", "image/png", png(), null);
        mediaManager.removeMediaFile(TestUtils.getManagedWebsite(blog), mediaManager.getMediaFile(doomed));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        String text = media(blog, "notes.txt", "text/plain", "notes".getBytes(StandardCharsets.UTF_8), null);

        for (String id : List.of(foreign, hidden, doomed, text)) {
            setFavicon(blog, id);
            assertEquals(PLATFORM_TAG, iconTag(fixture.render(blog, PageType.FRONT_DOOR)), id);
        }
    }

    @Test
    void faviconAppliesUnderEveryTheme() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog blog = fixture.blog("favall" + theme, theme, false);
            String id = media(blog, "icon.png", "image/png", png(), null);
            setFavicon(blog, id);
            for (PageType type : PageType.values()) {
                String body = fixture.render(blog, type);
                countTag(failures, theme + " " + type, body, iconTag(body));
                if (!body.contains("/favall" + theme + "/mediaresource/" + id + "\" rel=\"icon\" type=\"image/png\" />")
                        || body.contains("/favicon.svg")) {
                    failures.add(theme + " " + type + ": " + iconTag(body));
                }
            }
        }
        Weblog custom = fixture.blog("favallcustom", WeblogTheme.CUSTOM, false);
        setFavicon(custom, media(custom, "icon.png", "image/png", png(), null));
        String fallback = fixture.render(custom, PageType.PAGE);
        if (!iconTag(fallback).contains("/favallcustom/mediaresource/")) {
            failures.add("the fallback page template: " + iconTag(fallback));
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    /** Binding: a site serves its favicon from its own address, never the platform's. */
    @Test
    void onACustomDomainTheFaviconIsServedFromTheBlogsOwnAddress() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog blog = fixture.blog("favdom" + theme, theme, true);
            setFavicon(blog, media(blog, "icon.png", "image/png", png(), null));
            String host = SiteChromeFixture.customDomainOf(blog.getHandle());
            for (PageType type : PageType.values()) {
                String body = fixture.render(blog, type);
                String tag = iconTag(body);
                if (!tag.contains("href=\"https://" + host + "/") || tag.contains("localhost")
                        || body.contains("/favicon.svg")) {
                    failures.add(theme + " " + type + ": " + tag);
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    /** The cache rule: pages expire only through lastModified, which saving the setting moves. */
    @Test
    void faviconChangeBumpsLastModifiedSoCachedPageUpdates() throws Exception {
        Weblog blog = fixture.blog("favcache", "journal", false);
        String first = media(blog, "one.png", "image/png", png(), null);
        String second = media(blog, "two.png", "image/png", png(), null);
        assertEquals(PLATFORM_TAG, iconTag(cachedHome(blog)));
        assertEquals(PLATFORM_TAG, iconTag(cachedHome(blog)), "second read is the cached one");

        java.util.Date before = TestUtils.getManagedWebsite(blog).getLastModified();
        TestUtils.endSession(true);
        setFavicon(blog, first, false);
        java.util.Date after = TestUtils.getManagedWebsite(blog).getLastModified();
        TestUtils.endSession(true);
        assertTrue(after.after(before), "saving the favicon moved lastModified: " + before + " -> " + after);
        assertTrue(iconTag(cachedHome(blog)).contains("/mediaresource/" + first), "set");
        setFavicon(blog, second, false);
        assertTrue(iconTag(cachedHome(blog)).contains("/mediaresource/" + second), "changed");
        setFavicon(blog, null, false);
        assertEquals(PLATFORM_TAG, iconTag(cachedHome(blog)), "cleared");
    }

    private static final Pattern ICON = Pattern.compile("<link href=\"[^\"]*\" rel=\"icon\"[^>]*>");

    /** The one icon link of the page, whole. */
    static String iconTag(String body) {
        Matcher match = ICON.matcher(body);
        assertTrue(match.find(), "an icon link:\n" + body);
        String tag = match.group();
        assertFalse(match.find(), "only one icon link:\n" + body);
        return tag;
    }

    private static void setFavicon(Weblog blog, String id) throws Exception {
        setFavicon(blog, id, true);
    }

    /** Saves the favicon; {@code clearCaches} false leaves the render caches to expire on their own. */
    private static void setFavicon(Weblog blog, String id, boolean clearCaches) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setFaviconId(id);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        if (clearCaches) {
            RenderingTestSupport.clearRenderCaches();
        }
    }

    private static String cachedHome(Weblog blog) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(
                "/pressroom-ui/rendering/page", "/" + blog.getHandle() + "/");
        request.removeAttribute("skipCache");
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
        assertEquals(200, response.getStatus());
        TestUtils.endSession(true);
        return response.getContentAsString();
    }

    private static byte[] png() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB), "png", bytes));
        return bytes.toByteArray();
    }

    /** A file in the blog's default folder, or in a private folder of this name; its id. */
    private static String media(Weblog blog, String name, String contentType, byte[] content, String privateFolder)
            throws Exception {
        PropertiesManager properties = TestUtils.weblogger().getPropertiesManager();
        Map<String, RuntimeConfigProperty> config = properties.getProperties();
        config.get("uploads.enabled").setValue("true");
        properties.saveProperties(config);
        TestUtils.weblogger().flush();
        MediaFileManager mediaManager = TestUtils.weblogger().getMediaFileManager();
        Weblog managed = TestUtils.getManagedWebsite(blog);
        MediaFileDirectory directory = mediaManager.getDefaultMediaFileDirectory(managed);
        if (privateFolder != null) {
            directory = mediaManager.createMediaFileDirectory(managed, privateFolder);
            directory.setPrivate(true);
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
            managed = TestUtils.getManagedWebsite(blog);
            directory = mediaManager.getMediaFileDirectoryByName(managed, privateFolder);
        }
        MediaFile file = new MediaFile();
        file.setName(name);
        file.setDirectory(directory);
        file.setWeblog(managed);
        file.setContentType(contentType);
        file.setInputStream(new ByteArrayInputStream(content));
        PressroomMessages messages = new PressroomMessages();
        mediaManager.createMediaFile(managed, file, messages);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        assertTrue(file.getId() != null && mediaManager.getMediaFile(file.getId()) != null, "stored " + name);
        return file.getId();
    }

    static void countTag(List<String> failures, String label, String body, String tag) {
        int count = body.split(java.util.regex.Pattern.quote(tag), -1).length - 1;
        if (count != 1) {
            failures.add(label + ": expected the tag once, found " + count);
        }
    }
}
