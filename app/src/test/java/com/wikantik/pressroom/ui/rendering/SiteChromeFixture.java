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

import java.net.URI;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.config.StaticConfigOverride;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A blog of every page type, on every bundled theme, with or without a custom
 * domain, rendered through the real page and search servlets: the fixture of
 * the "site chrome" tests (sites phase 1, a blog with a custom domain renders
 * without platform chrome). Tasks 4, 5 and 7 of that plan reuse it.
 *
 * <p>Life cycle: {@link #setUp()} in the test's {@code @BeforeEach} (the
 * rendering runtime, a site space, an admin who owns every blog, and one
 * OTHER blog with posts, so every piece that reaches across blogs has
 * something to show), {@link #tearDown()} in its {@code @AfterEach}. Each
 * {@link #blog} has a front door, two nav pages, two categories of its own and
 * two posts that share words with the other blog's.
 *
 * <p>{@link #PLATFORM_MARKERS} names the markup of every platform piece (the
 * plan's executor-notes table); {@link #platformPiecesIn} finds them in a
 * page's own markup, with the contents of its style and script blocks left
 * out (the head carries the rules for the site bar whether or not the bar is
 * on the page). {@link #foreignLinksIn} lists the links that leave the blog.
 * A new platform piece guards on {@code siteChrome} and joins the list.
 */
public final class SiteChromeFixture {

    /** The page types a blog serves; each renders at its own address. */
    public enum PageType { FRONT_DOOR, PAGE, POSTS, ENTRY, CATEGORY, SEARCH }

    /** The bundled themes on disk; there is no {@code site} theme until phase 2. */
    public static final List<String> THEMES = List.of("frontpage", "journal", "portfolio", "travel");

    /**
     * The CSS classes (matched as a part of any class token) and attributes
     * (matched as the start of an attribute name, {@code data-} ones) of the
     * platform pieces. Matched on markup only: the contents of style and
     * script blocks are not looked at.
     */
    public static final List<String> PLATFORM_MARKERS = List.of(
            // 1 the site bar
            "site-bar",
            // 2 account and sign-in links: site bar, colophon, frontpage top bar, You menu, provider button
            "-account", "-sign-in", "you-menu", "g-signin", "data-sign-in-return",
            // 9 the colophon's account links, version and release date
            "colophon-account", "colophon-version", "colophon-released",
            // 8 More from the site, Places you've been and its recorder
            "more-from-site", "places-been", "data-places-record",
            // 3-6 follow, save, reader rows and script
            "reader-follow", "reader-save", "reader-row", "data-reader",
            // 13 the frontpage theme's account block
            "fd-topbar-links",
            // 10 Nearby posts from other blogs
            "entry-more-blog",
            // 11 search: the other blogs' group and the whole-site link
            "search-group-other", "search-site",
            // 7 the comment form (its slot, which the comment script fills) and sign-in text
            "comments-slot", "comment-form", "data-msg-sign-in");

    /**
     * Main-address paths a site page may still name: static assets (the
     * favicon and the bundled scripts, styles and fonts) and the two
     * endpoints exempt from the control-plane redirect, which the contact and
     * subscribe forms post to. None is a link a reader follows off the blog.
     * The privacy link's fallback to {@code site.privacy.page} (an absolute
     * main-address url by the spec) is Task 3's and is not set here.
     */
    public static final List<String> PLATFORM_LINK_ALLOW = List.of(
            "/favicon.svg",
            "/webjars/",
            "/themes/",
            "/pressroom-ui/scripts/",
            "/pressroom-ui/styles/",
            "/newsletter/subscribe",
            "/pressroom-ui/rendering/contact.rol");

    static final String PAGE_SERVLET = "/pressroom-ui/rendering/page";
    static final String SEARCH_SERVLET = "/pressroom-ui/rendering/search";
    static final String SEARCH_WORD = "harbour";
    static final String FRONT_SLUG = "welcome";
    static final String PAGE_SLUG = "about-us";
    static final String SECOND_PAGE_SLUG = "visit";
    static final String CATEGORY = "Harbours";
    static final String SECOND_CATEGORY = "Hills";

    /** The application roots (pressroom.properties, {@code appProtectedUrls}): never a blog's path. */
    static final Set<String> APP_ROOTS = Set.of("pressroom-ui", "images", "theme", "themes", "index.jsp",
            "favicon.svg", "robots.txt", "sitemap.xml", "webjars", "api", "newsletter");

    private static final String MAIN_ABSOLUTE = "http://localhost:8080/pressroom";
    private static final String MAIN_HOST = "localhost";
    private static final String DOMAIN_SUFFIX = ".sites.example.com";
    private static final String MAIN_RELATIVE = "/pressroom";
    private static final Pattern STYLE_OR_SCRIPT = Pattern.compile(
            "(<(style|script)\\b[^>]*>).*?(</\\2>)", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("<[a-zA-Z][^>]*>");
    private static final Pattern CLASS_ATTR = Pattern.compile("\\sclass=\"([^\"]*)\"");
    private static final Pattern ATTR_NAME = Pattern.compile("\\s([a-zA-Z][a-zA-Z0-9-]*)(?=[\\s=>/])");
    private static final Pattern LINK = Pattern.compile(
            "<(?:a|form)\\b[^>]*?\\s(?:href|action)=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);

    private final String prefix;
    private final List<Weblog> blogs = new ArrayList<>();
    private final Map<String, String> originalProperties = new LinkedHashMap<>();
    private User admin;
    private Weblog other;

    /** @param prefix a short lower-case word that keeps this class's handles and user names apart */
    public SiteChromeFixture(String prefix) {
        this.prefix = prefix;
    }

    public void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        admin = TestUtils.setupUser(prefix + "admin");
        TestUtils.weblogger().getUserManager().grantRole("admin", admin);
        TestUtils.endSession(true);
        TestUtils.weblogger().getWeblogManager().getOrCreateSiteSpace(
                TestUtils.weblogger().getUserManager().getUserByUserName(admin.getUserName()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        setProperty("site.name", "Chrome Site");
        setProperty("site.frontpage.page", "");
        setProperty("site.frontpage.weblog.handle", "");
        other = newBlog(prefix + "other", "Other Chrome Blog", "journal", null);
        post(other, prefix + "-other-0", "Harbour walk elsewhere", 30, null);
        post(other, prefix + "-other-1", "Harbour lights elsewhere", 31, null);
        refresh();
    }

    public void tearDown() throws Exception {
        if (!originalProperties.isEmpty()) {
            PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
            Map<String, RuntimeConfigProperty> config = pmgr.getProperties();
            originalProperties.forEach((name, value) -> config.get(name).setValue(value));
            pmgr.saveProperties(config);
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
        }
        WeblogManager weblogs = TestUtils.weblogger().getWeblogManager();
        Weblog site = weblogs.getSiteSpace();
        if (site != null) {
            weblogs.removeWeblog(site);
        }
        TestUtils.endSession(true);
        for (Weblog blog : blogs) {
            Weblog managed = TestUtils.getManagedWebsite(blog);
            managed.setFrontPageId(null);
            weblogs.saveWeblog(managed);
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
            TestUtils.weblogger().getWeblogPageManager().removePages(TestUtils.getManagedWebsite(blog));
            TestUtils.endSession(true);
            TestUtils.teardownWeblog(blog.getId());
        }
        TestUtils.endSession(true);
        if (admin != null) {
            TestUtils.teardownUser(admin.getUserName());
        }
        TestUtils.endSession(true);
        TestUtils.weblogger().getVirtualHostRegistry().invalidate();
        refresh();
        RenderingTestSupport.clearRenderCaches();
    }

    /** The owner of every blog here: an admin, so an author for the account links. */
    public String ownerName() {
        return admin.getUserName();
    }

    /** The custom domain {@link #blog} gives a blog with one. */
    public static String customDomainOf(String handle) {
        return handle + DOMAIN_SUFFIX;
    }

    /**
     * A blog on {@code theme}, with comments on, a front door
     * ({@value #FRONT_SLUG}), two nav pages ({@value #PAGE_SLUG} and
     * {@value #SECOND_PAGE_SLUG}, whose title needs escaping), the categories
     * {@value #CATEGORY} and {@value #SECOND_CATEGORY} and two posts in the
     * first; with {@code customDomain}, its domain is {@link #customDomainOf}.
     */
    public Weblog blog(String handle, String theme, boolean customDomain) throws Exception {
        Weblog blog = newBlog(handle, "Chrome Blog " + handle, theme,
                customDomain ? customDomainOf(handle) : null);
        WeblogCategory harbours = TestUtils.setupWeblogCategory(TestUtils.getManagedWebsite(blog), CATEGORY);
        TestUtils.setupWeblogCategory(TestUtils.getManagedWebsite(blog), SECOND_CATEGORY);
        TestUtils.endSession(true);
        post(blog, handle + "-0", "Harbour at dawn", 10, harbours.getName());
        post(blog, handle + "-1", "Harbour at dusk", 11, harbours.getName());
        savePage(blog, FRONT_SLUG, "Welcome aboard", 0);
        savePage(blog, PAGE_SLUG, "About us", 1);
        savePage(blog, SECOND_PAGE_SLUG, "Visit & stay", 2);
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setFrontPageId(TestUtils.weblogger().getWeblogPageManager().getPageBySlug(managed, FRONT_SLUG).getId());
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        refresh();
        RenderingTestSupport.clearRenderCaches();
        return TestUtils.getManagedWebsite(blog);
    }

    /** The page of this type, signed out. */
    public String render(Weblog blog, PageType type) throws Exception {
        return renderAs(null, blog, type);
    }

    /** The page of this type, signed in as {@code userName} (null: signed out). */
    public String renderAs(String userName, Weblog blog, PageType type) throws Exception {
        String handle = blog.getHandle();
        MockHttpServletRequest request = switch (type) {
            case FRONT_DOOR -> RenderingTestSupport.anonymousGet(PAGE_SERVLET, "/" + handle + "/");
            case PAGE -> RenderingTestSupport.anonymousGet(PAGE_SERVLET, "/" + handle + "/" + PAGE_SLUG);
            case POSTS -> RenderingTestSupport.anonymousGet(PAGE_SERVLET, "/" + handle + "/posts");
            case ENTRY -> RenderingTestSupport.anonymousGet(PAGE_SERVLET, "/" + handle + "/entry/" + handle + "-0");
            case CATEGORY -> RenderingTestSupport.anonymousGet(PAGE_SERVLET, "/" + handle + "/category/" + CATEGORY);
            case SEARCH -> {
                MockHttpServletRequest search = RenderingTestSupport.anonymousGet(SEARCH_SERVLET, "/" + handle);
                search.setParameter("q", SEARCH_WORD);
                yield search;
            }
        };
        if (userName != null) {
            request.setUserPrincipal(new UsernamePasswordAuthenticationToken(userName, "n/a",
                    AuthorityUtils.createAuthorityList("ROLE_USER")));
        }
        MockHttpServletResponse response = RenderingTestSupport.execute(
                type == PageType.SEARCH ? RenderingTestSupport.searchServlet() : RenderingTestSupport.pageServlet(),
                request);
        String body = response.getContentAsString();
        assertEquals(200, response.getStatus(), handle + " " + type + ":\n" + body);
        TestUtils.endSession(true);
        return body;
    }

    /**
     * Reader sign-in on (an OIDC client configured): the provider button, the
     * reader's controls and its script, wherever the blog allows them. Close
     * to turn it off again.
     */
    public static AutoCloseable ssoOn() {
        StaticConfigOverride id = StaticConfigOverride.set("sso.oidc.client.id", "chrome-client");
        StaticConfigOverride secret = StaticConfigOverride.set("sso.oidc.client.secret", "chrome-secret");
        RenderingTestSupport.clearRenderCaches();
        return () -> {
            secret.close();
            id.close();
            RenderingTestSupport.clearRenderCaches();
        };
    }

    /** The markup of a page with the contents of its style and script blocks left out (the tags stay). */
    static String markup(String body) {
        return STYLE_OR_SCRIPT.matcher(body).replaceAll("$1$3");
    }

    /** Every {@link #PLATFORM_MARKERS} entry the page's markup carries, in list order. */
    public static List<String> platformPiecesIn(String body) {
        Set<String> classes = new LinkedHashSet<>();
        Set<String> attributes = new LinkedHashSet<>();
        Matcher tag = TAG.matcher(markup(body));
        while (tag.find()) {
            String text = tag.group();
            Matcher cls = CLASS_ATTR.matcher(text);
            while (cls.find()) {
                for (String token : cls.group(1).trim().split("\\s+")) {
                    classes.add(token);
                }
            }
            Matcher attr = ATTR_NAME.matcher(text);
            while (attr.find()) {
                attributes.add(attr.group(1).toLowerCase(Locale.ROOT));
            }
        }
        List<String> found = new ArrayList<>();
        for (String marker : PLATFORM_MARKERS) {
            boolean hit = marker.startsWith("data-")
                    ? attributes.stream().anyMatch(name -> name.startsWith(marker))
                    : classes.stream().anyMatch(token -> token.contains(marker));
            if (hit) {
                found.add(marker);
            }
        }
        return found;
    }

    /**
     * Every link ({@code <a href>}, {@code <form action>}) on the page that
     * leaves the blog, except a main-address path on
     * {@link #PLATFORM_LINK_ALLOW}. The blog's own links are under its root:
     * {@code https://<domain>/pressroom/} with a custom domain, whose relative
     * form {@code /pressroom/<path>} is the blog too unless its first segment
     * is an application root ({@link #APP_ROOTS}); {@code /pressroom/<handle>/}
     * (absolute or relative) without one. Fragments, queries and mailto/tel
     * links stay on the page. Other blogs are always linked absolutely, at the
     * main address or at their own domain. A third party's address (a post's
     * share links, a link an author wrote) is not the platform's and is not
     * listed: a site keeps its share row.
     */
    public static List<String> foreignLinksIn(Weblog blog, String body) {
        String domain = blog.getCustomDomain();
        boolean addressed = domain != null && !domain.isBlank();
        String handle = blog.getHandle();
        List<String> foreign = new ArrayList<>();
        Matcher link = LINK.matcher(markup(body));
        while (link.find()) {
            String href = link.group(1).replace("&amp;", "&");
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("?")
                    || href.startsWith("mailto:") || href.startsWith("tel:")) {
                continue;
            }
            String onMain = null;
            if (href.startsWith(MAIN_ABSOLUTE)) {
                onMain = href.substring(MAIN_ABSOLUTE.length());
            } else if (href.startsWith(MAIN_RELATIVE + "/")) {
                onMain = href.substring(MAIN_RELATIVE.length());
                String first = onMain.substring(1).split("[/?#]", 2)[0];
                if (addressed && !APP_ROOTS.contains(first)) {
                    // relative, so on whichever host serves the page: the blog's own domain
                    continue;
                }
            } else if (addressed && underRoot(href, "https://" + domain.trim() + MAIN_RELATIVE)) {
                continue;
            } else if (thirdParty(href)) {
                continue;
            }
            if (onMain != null && !addressed && underRoot(onMain, "/" + handle)) {
                continue;
            }
            String path = onMain;
            if (path != null && PLATFORM_LINK_ALLOW.stream().anyMatch(path::startsWith)) {
                continue;
            }
            foreign.add(href);
        }
        return foreign;
    }

    /** An absolute address on a host that is neither the main address nor any blog's domain. */
    private static boolean thirdParty(String href) {
        String host;
        try {
            host = URI.create(href).getHost();
        } catch (IllegalArgumentException e) {
            return false; // unparsable: listed, to be looked at
        }
        return host != null && !host.equals(MAIN_HOST) && !host.endsWith(DOMAIN_SUFFIX);
    }

    /** {@code href} is {@code root} itself or under it (a path, query or fragment follows). */
    private static boolean underRoot(String href, String root) {
        return href.equals(root) || href.startsWith(root + "/") || href.startsWith(root + "?")
                || href.startsWith(root + "#");
    }

    private Weblog newBlog(String handle, String name, String theme, String domain) throws Exception {
        Weblog blog = TestUtils.setupWeblog(handle, admin);
        TestUtils.endSession(true);
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setName(name);
        managed.setEditorTheme(theme);
        managed.setCommentsEnabled(Boolean.TRUE);
        managed.setCustomDomain(domain);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        blogs.add(managed);
        return managed;
    }

    private void post(Weblog blog, String anchor, String title, int minutesAgo, String categoryName)
            throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        WeblogEntry entry = new WeblogEntry();
        entry.setTitle(title);
        entry.setText("Harbour body of " + anchor);
        entry.setAnchor(anchor);
        Timestamp when = new Timestamp(System.currentTimeMillis() - minutesAgo * 60_000L);
        entry.setPubTime(when);
        entry.setUpdateTime(when);
        entry.setStatus(WeblogEntry.PubStatus.PUBLISHED);
        entry.setWebsite(managed);
        entry.setCreatorUserName(admin.getUserName());
        entry.setCategory(categoryName == null ? managed.getWeblogCategories().iterator().next()
                : TestUtils.categoryNamed(managed, categoryName));
        TestUtils.weblogger().getWeblogEntryManager().saveWeblogEntry(entry);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static void savePage(Weblog blog, String slug, String title, int navOrder) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(blog));
        page.setSlug(slug);
        page.setTitle(title);
        page.setContent("Body of " + slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setShowInNav(true);
        page.setNavOrder(navOrder);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static void refresh() throws Exception {
        TestUtils.weblogger().getDiscoveryManager().refresh();
        TestUtils.endSession(true);
    }

    private void setProperty(String name, String value) throws Exception {
        PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
        Map<String, RuntimeConfigProperty> config = pmgr.getProperties();
        originalProperties.computeIfAbsent(name, key -> config.get(key).getValue());
        config.get(name).setValue(value);
        pmgr.saveProperties(config);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }
}
