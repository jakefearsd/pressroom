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

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The three menu macros no bundled theme calls but a custom theme may (the
 * custom-theme API of {@code weblog.vm}): the legacy page menu (the site's
 * link, new entry, settings, sign in and out) and the author and admin menus
 * into the admin. On a site (a blog with a custom domain, sites phase 1) each
 * emits nothing; on a platform blog each still renders. Evaluated through the
 * real Velocity engine with plain maps standing in for the models, as
 * {@code MenuChromeCharacterisationTest} does.
 */
class SiteChromeCustomThemeMacrosTest {

    private static final Path WEBLOG_VM = Path.of("src/main/webapp/WEB-INF/velocity/weblog.vm");

    private static final Map<String, Object> MENU = Map.of("tabs", List.of(
            Map.of("key", "tab", "items", List.of(Map.of("key", "item", "action", "entryAdd")))));

    @Test
    void theCustomThemeMenusEmitNothingOnASite() throws Exception {
        for (String call : List.of("showPageMenu($model.weblog)", "showAuthorMenu(true)", "showAuthorMenu(false)",
                "showAdminMenu(true)", "showAdminMenu(false)")) {
            String html = render(call, true);
            assertTrue(html.isBlank(), call + " on a site:\n" + html);
        }
    }

    @Test
    void theCustomThemeMenusStillRenderOnAPlatformBlog() throws Exception {
        assertTrue(render("showPageMenu($model.weblog)", false).contains("class=\"rNavigationBar\""));
        assertTrue(render("showAuthorMenu(true)", false).contains("class=\"rMenu\""));
        assertTrue(render("showAdminMenu(false)", false).contains("<a href="));
    }

    private static String render(String call, boolean siteChrome) throws Exception {
        VelocityContext context = new VelocityContext();
        context.put("model", Map.of("weblog", Map.of("siteChrome", siteChrome, "handle", "macroblog")));
        context.put("menuModel", Map.of("authorMenu", MENU, "adminMenu", MENU));
        VelocityEngine engine = new VelocityEngine();
        engine.init();
        StringWriter out = new StringWriter();
        engine.evaluate(context, out, "custom-theme-macros",
                Files.readString(WEBLOG_VM, StandardCharsets.UTF_8) + "\n#" + call + "\n");
        return out.toString();
    }
}
