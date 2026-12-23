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

package com.wikantik.pressroom.ui.controllers;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Characterisation test: written before the refactor, passes against the old code.
 *
 * <p>Pins what every concrete {@link UISecurityEnforced} controller declares: whether it needs a
 * signed-in user, a weblog, which weblog and global permission actions, and whether it works on the
 * site space. The security boundary reads exactly these five answers, so a structural change to how
 * a controller declares them must leave this table untouched. The classes are found by a classpath
 * scan, so a controller added without a row here fails the test and its author must decide the row.
 */
class SecurityDeclarationSnapshotTest {

    /** One row per controller: user, weblog, weblog actions, global actions, site space. */
    private static final Map<String, String> EXPECTED = Map.ofEntries(
            Map.entry("AccountController", "user=true weblog=false weblogActions=[] globalActions=[comment] siteSpace=false"),
            Map.entry("AdminActionsApi", "user=true weblog=true weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("AdminApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("AdminLockedController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("AdminSiteStatusApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("AdminSiteThemeApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("AdminTrafficApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("AgentsApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("AppShellController", "user=true weblog=false weblogActions=[] globalActions=[login] siteSpace=false"),
            Map.entry("AuditApi", "user=true weblog=true weblogActions=[edit_draft] globalActions=[] siteSpace=false"),
            Map.entry("BusinessesApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("CategoriesApi", "user=true weblog=true weblogActions=[post] globalActions=[] siteSpace=false"),
            Map.entry("CategoriesReadApi", "user=true weblog=true weblogActions=[edit_draft] globalActions=[] siteSpace=false"),
            Map.entry("CommentsApi", "user=true weblog=true weblogActions=[post] globalActions=[] siteSpace=false"),
            Map.entry("CommentsController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("ContactController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("EntriesApi", "user=true weblog=true weblogActions=[edit_draft] globalActions=[] siteSpace=false"),
            Map.entry("EntriesTrashApi", "user=true weblog=true weblogActions=[post] globalActions=[] siteSpace=false"),
            Map.entry("EntriesWriteApi", "user=true weblog=true weblogActions=[edit_draft] globalActions=[] siteSpace=false"),
            Map.entry("EntryActionsApi", "user=true weblog=true weblogActions=[post] globalActions=[] siteSpace=false"),
            Map.entry("InstallController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("LoginController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("MediaApi", "user=true weblog=true weblogActions=[post] globalActions=[] siteSpace=true"),
            Map.entry("MediaReadApi", "user=true weblog=true weblogActions=[edit_draft] globalActions=[] siteSpace=true"),
            Map.entry("MembersApi", "user=true weblog=true weblogActions=[admin] globalActions=[] siteSpace=false"),
            Map.entry("MenuApi", "user=true weblog=true weblogActions=[admin] globalActions=[login] siteSpace=false"),
            Map.entry("NewsletterController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("PagesApi", "user=true weblog=true weblogActions=[post] globalActions=[] siteSpace=true"),
            Map.entry("PasswordResetController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("ReaderStateController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("RedirectController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("RedirectsApi", "user=true weblog=true weblogActions=[post] globalActions=[] siteSpace=false"),
            Map.entry("RelatedBlogsApi", "user=true weblog=true weblogActions=[admin] globalActions=[] siteSpace=false"),
            Map.entry("RelatedPostsApi", "user=true weblog=true weblogActions=[admin] globalActions=[] siteSpace=false"),
            Map.entry("SeoController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("SiteDirectoryController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("AccountsApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("SiteTokensApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("StylesheetApi", "user=true weblog=true weblogActions=[admin] globalActions=[login] siteSpace=false"),
            Map.entry("SubmissionsApi", "user=true weblog=true weblogActions=[post] globalActions=[login] siteSpace=false"),
            Map.entry("TemplatesApi", "user=true weblog=true weblogActions=[admin] globalActions=[login] siteSpace=false"),
            Map.entry("TrafficApi", "user=true weblog=true weblogActions=[admin] globalActions=[] siteSpace=false"),
            Map.entry("UnsubscribeController", "user=false weblog=false weblogActions=[] globalActions=[] siteSpace=false"),
            Map.entry("UserWeblogsApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false"),
            Map.entry("WeblogBusinessesApi", "user=true weblog=true weblogActions=[admin] globalActions=[] siteSpace=false"),
            Map.entry("WeblogCreateApi", "user=true weblog=false weblogActions=[] globalActions=[login] siteSpace=false"),
            Map.entry("WeblogReadApi", "user=true weblog=true weblogActions=[edit_draft] globalActions=[login] siteSpace=false"),
            Map.entry("WeblogSettingsApi", "user=true weblog=true weblogActions=[admin] globalActions=[login] siteSpace=false"),
            Map.entry("WeblogThemesApi", "user=true weblog=true weblogActions=[admin] globalActions=[login] siteSpace=false"),
            Map.entry("WeblogsApi", "user=true weblog=false weblogActions=[] globalActions=[admin] siteSpace=false")
    );

    private static String describe(UISecurityEnforced c) {
        return "user=" + c.isUserRequired()
                + " weblog=" + c.isWeblogRequired()
                + " weblogActions=" + c.requiredWeblogPermissionActions()
                + " globalActions=" + c.requiredGlobalPermissionActions()
                + " siteSpace=" + c.allowsSiteSpace();
    }

    private static Map<String, String> actual() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(UISecurityEnforced.class));
        Map<String, String> rows = new TreeMap<>();
        for (BeanDefinition def : scanner.findCandidateComponents("com.wikantik.pressroom.ui")) {
            String name = def.getBeanClassName();
            if (ReaderRefusalSweepTest.isTestFixture(name)) {
                continue;
            }
            rows.put(name.substring(name.lastIndexOf('.') + 1), describe(instantiate(name)));
        }
        return rows;
    }

    private static UISecurityEnforced instantiate(String className) {
        try {
            Class<?> type = Class.forName(className);
            Constructor<?> widest = Stream.of(type.getConstructors())
                    .max(Comparator.comparingInt(Constructor::getParameterCount))
                    .orElseThrow(() -> new IllegalStateException(className + " has no public constructor"));
            assert !Modifier.isAbstract(type.getModifiers());
            Object[] args = Stream.of(widest.getParameterTypes()).map(Mockito::mock).toArray();
            return (UISecurityEnforced) widest.newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(className + " could not be built from mocks: " + e, e);
        }
    }

    @Test
    void everyControllerDeclaresExactlyWhatItDeclaredBefore() {
        assertEquals(new TreeMap<>(EXPECTED), actual());
    }

    @Test
    void theTableCoversEveryConcreteControllerTheScanFinds() {
        // Guards the guard: a scan that silently found nothing would pass an empty table.
        assertEquals(EXPECTED.size(), actual().size());
        assertEquals(true, EXPECTED.size() > 40, "expected the full controller set, got " + EXPECTED.size());
    }

    /** Lists the scan result in the table's source form; run it to regenerate rows after a deliberate change. */
    @Test
    void dumpRowsWhenAsked() {
        if (System.getProperty("dumpSecurityRows") == null) {
            return;
        }
        List<String> out = actual().entrySet().stream()
                .map(e -> "            Map.entry(\"" + e.getKey() + "\", \"" + e.getValue() + "\")").toList();
        System.out.println("ROWS-BEGIN\n" + String.join(",\n", out) + "\nROWS-END");
    }
}
