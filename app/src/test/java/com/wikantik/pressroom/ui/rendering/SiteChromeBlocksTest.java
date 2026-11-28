/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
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

import java.util.ArrayList;
import java.util.List;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sites phase 1 and phase 3 together: a site (a blog with a custom domain, so no platform chrome)
 * whose page carries page blocks and whose nav is an owner's menu, on every bundled theme. The
 * blocks render with their styles and icon stylesheet once, the menu renders, and the blocks add
 * no platform piece and no link off the blog: the hero's and the card's page links and the posts
 * block's permalinks all stay on the site's own address.
 *
 * <p><strong>A characterisation test</strong>: written when the two phases were first merged, it
 * passed on arrival. It pins the combination neither phase's own tests render.
 */
class SiteChromeBlocksTest {

    private static final String BLOCKS = String.join("\n\n",
            "[hero side=\"left\" action=\"Plan a visit\" href=\"" + SiteChromeFixture.SECOND_PAGE_SLUG
                    + "\"]Welcome **aboard**[/hero]",
            "[features columns=\"2\"][feature icon=\"compass\" title=\"Moorings\"]Close by.[/feature]"
                    + "[feature title=\"Walks\"]Coastal.[/feature][/features]",
            "[section tone=\"accent\"]\nIn the band.\n\n[cards style=\"list\"][card title=\"Stay\" href=\""
                    + SiteChromeFixture.SECOND_PAGE_SLUG + "\"]Rooms.[/card][/cards]\n[/section]",
            "[timeline][event when=\"1890\" title=\"Built\"]Stone.[/event][/timeline]",
            "[posts count=\"2\" title=\"Lately\"]");

    private static final List<String> MARKUP = List.of("class=\"pb-hero pb-hero-left\"", "class=\"pb-button\"",
            "class=\"pb-features pb-cols-2\"", "class=\"pb-icon pb-icon-compass\"",
            "class=\"pb-section pb-tone-accent\"", "class=\"pb-cards-list\"", "class=\"pb-timeline\"",
            "class=\"pb-posts\"", "class=\"pb-post\"");

    private final SiteChromeFixture fixture = new SiteChromeFixture("chromeblocks");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void aSitePageWithBlocksAndAMenuRendersBothAndStaysOnTheSite() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog site = fixture.blog("blk" + theme, theme, true);
            WeblogPageManager pages = TestUtils.weblogger().getWeblogPageManager();
            WeblogPage page = pages.getPageBySlug(TestUtils.getManagedWebsite(site), SiteChromeFixture.PAGE_SLUG);
            page.setContent(BLOCKS);
            pages.savePage(page);
            WeblogMenuItem item = new WeblogMenuItem();
            item.setKind(MenuKind.PAGE);
            item.setPageId(page.getId());
            item.setLabel("Our story");
            TestUtils.weblogger().getWeblogMenuManager().replaceMenu(TestUtils.getManagedWebsite(site), List.of(item));
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
            RenderingTestSupport.clearRenderCaches();

            String body = fixture.render(site, PageType.PAGE);
            String where = theme + " site page";
            MARKUP.stream().filter(markup -> !body.contains(markup))
                    .forEach(markup -> failures.add(where + " lacks " + markup));
            if (StringUtils.countMatches(body, "/* Hero: media beside") != 1) {
                failures.add(where + " does not carry the base block styles once");
            }
            if (StringUtils.countMatches(body, "images/blocks/icons.css") != 1) {
                failures.add(where + " does not link the icon stylesheet once");
            }
            if (!body.contains("class=\"menu-item\"") && !body.contains("menu-item\"><a")) {
                failures.add(where + " lacks the owner's menu");
            }
            if (!body.contains(">Our story</a>")) {
                failures.add(where + " lacks the menu item's label");
            }
            List<String> pieces = SiteChromeFixture.platformPiecesIn(body);
            if (!pieces.isEmpty()) {
                failures.add(where + " carries platform pieces " + pieces);
            }
            List<String> foreign = SiteChromeFixture.foreignLinksIn(site, body);
            if (!foreign.isEmpty()) {
                failures.add(where + " links off the blog " + foreign);
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }
}
