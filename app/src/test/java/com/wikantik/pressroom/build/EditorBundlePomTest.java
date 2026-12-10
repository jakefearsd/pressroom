package com.wikantik.pressroom.build;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the JavaScript build that produces the editor bundle. The bundle is
 * built by Maven (frontend-maven-plugin + esbuild) and is not committed, so
 * the only thing that can rot is this wiring -- a plugin dropped from the
 * pom builds a WAR whose editor page loads a 404 and says nothing.
 */
class EditorBundlePomTest {

    private static final Path APP_POM = Path.of("pom.xml");
    private static final Path PARENT_POM = Path.of("..", "pom.xml");
    private static final Path PACKAGE_JSON = Path.of("frontend", "package.json");
    private static final Path HEAD_JSP = Path.of("src/main/webapp/WEB-INF/jsps/tiles/head.jsp");
    private static final Path WEBLOG_VM = Path.of("src/main/webapp/WEB-INF/velocity/weblog.vm");

    @Test
    void theFrontendPluginIsPinnedInTheParentAndExecutedInApp() throws IOException {
        String parent = Files.readString(PARENT_POM);
        assertTrue(parent.contains("<artifactId>frontend-maven-plugin</artifactId>"),
                "parent pluginManagement must declare frontend-maven-plugin");
        Matcher node = Pattern.compile("<nodeVersion>v(\\d+)\\.(\\d+)\\.(\\d+)</nodeVersion>").matcher(parent);
        assertTrue(node.find(), "nodeVersion must be pinned to an exact vX.Y.Z");
        assertEquals("26", node.group(1), "Node 26, the active LTS line (24 entered maintenance in October 2026)");
        String pinned = "v" + node.group(1) + "." + node.group(2) + "." + node.group(3);
        assertTrue(Files.readString(Path.of("..", "docs", "dev", "build-and-ci.md"))
                        .contains("fetches a pinned Node `" + pinned + "`"),
                "docs/dev/build-and-ci.md must name the Node the pom pins, " + pinned
                        + ": its rm -rf app/frontend/node advice is about exactly that bump");

        String app = Files.readString(APP_POM);
        int install = app.indexOf("<goal>install-node-and-npm</goal>");
        int ci = app.indexOf("<id>npm-ci</id>");
        int build = app.indexOf("<id>npm-build</id>");
        assertTrue(install > 0 && ci > install && build > ci,
                "install-node-and-npm, npm ci, npm run build must be declared in that order");
        assertTrue(app.contains("<workingDirectory>${project.basedir}/frontend</workingDirectory>"));
        assertTrue(app.contains("<id>npm-test</id>"), "the frontend node:test suite must run in the test phase");
    }

    /**
     * The outfiles must be the webapp root, not a classpath location, and the
     * difference is the whole difference between a working bundle and a 404
     * nobody notices until someone opens the page.
     *
     * <p>{@code DispatcherServlet} is mapped to {@code *.rol} only, so Spring
     * MVC's static-resource handling never sees an asset request and
     * {@code classpath:/static} is dead here. The servlet-spec classpath
     * location, {@code WEB-INF/classes/META-INF/resources}, is dead too: the
     * app ships as a Boot executable WAR, where {@code WEB-INF/classes} is a
     * nested classpath entry Boot's static-resource scan cannot open. Both
     * were tried and both 404'd; the browser suite is what said so.
     */
    @Test
    void theBundlesLandWhereTheShellLoadsThem() throws IOException {
        String build = Files.readString(Path.of("frontend", "build.mjs"));
        assertTrue(build.contains("src/main/webapp/pressroom-ui/app/admin.js")
                        || build.contains("../src/main/webapp/pressroom-ui/app/admin.js"),
                "esbuild outfile must be the webapp root, the only static location this "
                        + "deployment serves");
        assertFalse(build.contains("target/classes/"),
                "no classpath location is served here -- DispatcherServlet is mapped to *.rol "
                        + "only, and WEB-INF/classes is nested inside the executable WAR");
        assertFalse(build.contains("pressroom-editor.js"),
                "the standalone editor bundle is retired: the React admin bundles the editor");
    }

    /**
     * The reader's bundle (code highlighting, copy buttons, heading anchors) is
     * the admin bundle's twin: same build, same webapp-root location, for the
     * same reason -- it is the one static location this deployment serves. It
     * is loaded by the content-asset macro in {@code weblog.vm}, not by a JSP,
     * because it serves public pages.
     */
    @Test
    void theReaderBundleLandsBesideTheEditorBundleWhereWeblogVmLoadsIt() throws IOException {
        String build = Files.readString(Path.of("frontend", "build.mjs"));
        assertTrue(build.contains("src/content.js"), "build.mjs must bundle the reader entry");
        assertTrue(build.contains("src/main/webapp/pressroom-ui/scripts/pressroom-content.js"),
                "the reader bundle must land in the webapp root beside the admin bundle");
        assertTrue(build.contains("globalName: 'PressroomContent'"),
                "the macro calls window.PressroomContent.enhance, so the IIFE must expose it");
        String weblogVm = Files.readString(WEBLOG_VM);
        assertTrue(weblogVm.contains("$url.site/pressroom-ui/scripts/pressroom-content.js"),
                "the content-asset macro must load the bundle under the context path");
    }

    /**
     * The signed-in reader's client (0.18.0, Part E) is the content bundle's
     * twin: built from src/reader.js into the webapp root, git-ignored there,
     * and loaded by weblog.vm from the site under the context path, versioned.
     */
    @Test
    void theSignedInReaderBundleIsBuiltIgnoredAndLoadedFromTheSite() throws IOException {
        String build = Files.readString(Path.of("frontend", "build.mjs"));
        assertTrue(build.contains("entryPoints: ['src/reader.js']"), "build.mjs must bundle the reader client");
        assertTrue(build.contains("src/main/webapp/pressroom-ui/scripts/pressroom-reader.js"));
        String ignore = Files.readString(Path.of("..", ".gitignore"));
        assertTrue(ignore.contains("app/src/main/webapp/pressroom-ui/scripts/pressroom-reader.js"),
                "a build output under src/main/webapp must be git-ignored");
        String weblogVm = Files.readString(WEBLOG_VM);
        assertTrue(weblogVm.contains("<script defer src=\"$url.site/pressroom-ui/scripts/pressroom-reader.js?v="),
                "weblog.vm must load it deferred, under the context path, versioned");
    }

    /**
     * The public maps' Leaflet 2 (an ES-module-only npm package, hence a
     * bundle and not a webjar) is built to a global-L IIFE plus a stylesheet,
     * git-ignored, and loaded by weblog.vm versioned; it carries its licence.
     */
    @Test
    void theMapBundleIsBuiltIgnoredLoadedVersionedAndLicensed() throws IOException {
        String build = Files.readString(Path.of("frontend", "build.mjs"));
        assertTrue(build.contains("entryPoints: ['src/map.js']"), "build.mjs must bundle the map entry");
        assertTrue(build.contains("globalName: 'L'"), "the macro's script uses the global L");
        assertTrue(build.contains("src/main/webapp/pressroom-ui/scripts/pressroom-map.js"));
        assertTrue(build.contains("src/main/webapp/pressroom-ui/scripts/pressroom-map.css"));
        String ignore = Files.readString(Path.of("..", ".gitignore"));
        assertTrue(ignore.contains("app/src/main/webapp/pressroom-ui/scripts/pressroom-map.js"));
        assertTrue(ignore.contains("app/src/main/webapp/pressroom-ui/scripts/pressroom-map.css"));
        String weblogVm = Files.readString(WEBLOG_VM);
        assertTrue(weblogVm.contains("$url.site/pressroom-ui/scripts/pressroom-map.css?v="));
        assertTrue(weblogVm.contains("$url.site/pressroom-ui/scripts/pressroom-map.js?v="));
        String bundle = Files.readString(Path.of("src/main/webapp/pressroom-ui/scripts/pressroom-map.js"));
        assertTrue(bundle.startsWith("/*! Leaflet 2.") && bundle.substring(0, bundle.indexOf("*/")).contains("BSD-2-Clause"),
                bundle.substring(0, Math.min(120, bundle.length())));
    }

    /**
     * highlight.js is BSD-3-Clause, which asks a redistribution to carry its
     * copyright notice; every reader's browser receives this bundle, and
     * {@code legalComments: 'none'} strips the library's own comments. Reads
     * the built file, which the frontend build writes before tests run.
     */
    @Test
    void theReaderBundleCarriesHighlightJsLicenseNotice() throws IOException {
        String bundle = Files.readString(Path.of("src/main/webapp/pressroom-ui/scripts/pressroom-content.js"));

        assertTrue(bundle.startsWith("/*! highlight.js "), bundle.substring(0, Math.min(120, bundle.length())));
        String notice = bundle.substring(0, bundle.indexOf("*/") + 2);
        assertTrue(notice.contains("BSD-3-Clause") && notice.contains("Copyright (c) 2006, Ivan Sagalaev"), notice);
    }

    /**
     * The retired editor and the icon font that existed only for its toolbar.
     * Checked as raw text over the whole file rather than as a dependency
     * lookup, so a comment that still explains why they are there fails too --
     * a stale justification is how a deleted dependency comes back.
     */
    @Test
    void easyMdeAndFontAwesomeAreGone() throws IOException {
        String app = Files.readString(APP_POM);
        String head = Files.readString(HEAD_JSP);
        assertFalse(app.contains("easymde"), "pom still depends on easymde");
        assertFalse(app.contains("font-awesome"), "pom still depends on font-awesome");
        assertFalse(head.contains("easymde"), "head.jsp still loads easymde");
        assertFalse(head.contains("font-awesome"), "head.jsp still loads font-awesome");
    }

    @Test
    void nodeArtifactsAreIgnored() throws IOException {
        String ignore = Files.readString(Path.of("..", ".gitignore"));
        assertTrue(ignore.contains("app/frontend/node_modules/"));
        assertTrue(ignore.contains("app/frontend/node/"));
        // The bundle has to live under the webapp root to be served at all
        // (see above), which puts a build output inside src/. Ignoring it is
        // what keeps it from being committed by the next `git add -A`.
        assertTrue(ignore.contains("app/src/main/webapp/pressroom-ui/scripts/pressroom-content.js"),
                "the reader bundle must be git-ignored too: it lives under src/main/webapp too");
        assertTrue(ignore.contains("app/src/main/webapp/pressroom-ui/app/admin.js\n"),
                "the React admin bundle must be git-ignored: it lives under src/main/webapp");
        assertTrue(ignore.contains("app/src/main/webapp/pressroom-ui/app/admin.css"));
        assertTrue(ignore.contains("app/frontend/src/admin/api/schema.d.ts"),
                "the types generated from the API snapshot are a build output");
        assertTrue(Files.exists(PACKAGE_JSON.resolveSibling("package-lock.json")),
                "package-lock.json must be committed so npm ci is reproducible");
    }

    /**
     * The React admin: one bundle, unhashed, beside the {@code .rol} shell route,
     * type-checked before it is built, and gated by Vitest, ESLint and the
     * existing node:test suite in the same {@code npm test} (spec A2).
     */
    @Test
    void theReactAdminBundleIsBuiltTypeCheckedAndTested() throws IOException {
        String build = Files.readString(Path.of("frontend", "build.mjs"));
        assertTrue(build.contains("src/admin/main.tsx"), "build.mjs must bundle the React admin entry");
        assertTrue(build.contains("src/main/webapp/pressroom-ui/app/admin.js"),
                "the React admin bundle must land in the webapp root, beside the shell route");
        assertTrue(build.contains("--watch"), "npm run watch is the dev loop (./pressroom dev serves the webapp root)");
        String scripts = Files.readString(PACKAGE_JSON);
        assertTrue(scripts.contains("\"build\": \"openapi-typescript src/admin/api/openapi.json -o "
                + "src/admin/api/schema.d.ts && tsc --noEmit --incremental --tsBuildInfoFile .tsbuildinfo "
                + "&& node build.mjs\""),
                "a type error must fail the build, after the types are generated from the snapshot; the "
                        + "type check is incremental (its state outside node_modules, ignored by git)");
        assertTrue(Files.readString(Path.of("..", ".gitignore")).contains("app/frontend/.tsbuildinfo"),
                "the type checker's state is never committed");
        assertTrue(scripts.contains("\"watch\": \"node build.mjs --watch\""));
        assertTrue(scripts.contains("node --test") && scripts.contains("eslint --max-warnings=0")
                && scripts.contains("vitest run --coverage"),
                "npm test runs node:test, ESLint with zero warnings, and Vitest with its coverage floor");
        assertTrue(Files.readString(Path.of("frontend", "vitest.config.ts"))
                        .contains("thresholds: { lines: 98.2, branches: 91.3, functions: 95.8, statements: 98.0 }"),
                "the coverage floor on src/admin (ratchet up only)");
    }

    /**
     * ESLint keeps a cache keyed on file content, so a rebuild relints only what
     * changed (about 5 s to 0.6 s). It lives outside node_modules, which npm ci
     * deletes on every build, and git ignores it; CI's fresh checkout has none
     * and so always lints everything.
     */
    @Test
    void eslintCachesByContentOutsideNodeModules() throws IOException {
        String scripts = Files.readString(PACKAGE_JSON);
        assertTrue(scripts.contains("eslint --max-warnings=0 --cache --cache-strategy content "
                + "--cache-location .eslintcache ."), scripts);
        assertTrue(Files.readString(Path.of("..", ".gitignore")).contains("app/frontend/.eslintcache"),
                "the cache is never committed");
    }
}
