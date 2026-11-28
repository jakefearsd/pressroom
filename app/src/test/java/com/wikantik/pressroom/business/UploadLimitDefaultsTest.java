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
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.config.runtime.ConfigDef;
import com.wikantik.pressroom.config.runtime.DisplayGroup;
import com.wikantik.pressroom.config.runtime.PropertyDef;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.ui.controllers.MediaUploads;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shipped upload limits: 25 MB per file and 1 GB per blog, so a document (a PDF, a
 * spreadsheet) fits where the old 2 MB / 20 MB defaults refused it. The limits are MB floats.
 * A stored value always beats the default, which is what makes "an install that set its own
 * limit keeps it" true on upgrade.
 */
class UploadLimitDefaultsTest {

    private static final String FILE = "uploads.file.maxsize";
    private static final String DIR = "uploads.dir.maxsize";

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
    }

    @Test
    void defaultsAre25MbPerFileAnd1GbPerBlog() throws Exception {
        assertEquals("25.00", propertyDef(FILE).getDefaultValue());
        assertEquals("1024.00", propertyDef(DIR).getDefaultValue());

        // What a fresh install stores, then what the upload code makes of it.
        Map<String, RuntimeConfigProperty> seeded = seedInto(new HashMap<>());
        assertEquals("25.00", seeded.get(FILE).getValue());
        assertEquals("1024.00", seeded.get(DIR).getValue());

        String previous = stored(FILE);
        try {
            store(FILE, seeded.get(FILE).getValue());
            assertEquals(25L * 1024 * 1024, MediaUploads.maxFileBytes());
        } finally {
            store(FILE, previous);
        }
    }

    @Test
    void anInstallThatSetItsOwnValueKeepsIt() throws Exception {
        String previous = stored(FILE);
        try {
            store(FILE, "2.00");
            assertEquals("2.00", WebloggerRuntimeConfig.getProperty(FILE));
            assertEquals(2L * 1024 * 1024, MediaUploads.maxFileBytes());
        } finally {
            store(FILE, previous);
        }
    }

    @Test
    void springMultipartLimitIsAboveTheDefault() throws IOException {
        Properties application = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("src/main/resources/application.properties"))) {
            application.load(in);
        }
        for (String key : new String[] {"spring.servlet.multipart.max-file-size",
                                        "spring.servlet.multipart.max-request-size"}) {
            String raw = application.getProperty(key);
            assertNotNull(raw, key);
            assertTrue(raw.endsWith("B"), key + " is written in bytes: " + raw);
            long bytes = Long.parseLong(raw.substring(0, raw.length() - 1));
            assertTrue(bytes >= 25L * 1024 * 1024,
                    key + " would undercut the 25 MB default: " + raw);
        }
    }

    private static Map<String, RuntimeConfigProperty> seedInto(Map<String, RuntimeConfigProperty> props)
            throws Exception {
        PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
        Method seed = pmgr.getClass().getDeclaredMethod("initializeMissingProps", Map.class);
        seed.setAccessible(true);
        seed.invoke(pmgr, props);
        return props;
    }

    private static String stored(String name) throws Exception {
        return TestUtils.weblogger().getPropertiesManager().getProperties().get(name).getValue();
    }

    private static void store(String name, String value) throws Exception {
        PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
        Map<String, RuntimeConfigProperty> config = pmgr.getProperties();
        config.get(name).setValue(value);
        pmgr.saveProperties(config);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static PropertyDef propertyDef(String name) {
        for (ConfigDef configDef : WebloggerRuntimeConfig.getRuntimeConfigDefs().getConfigDefs()) {
            for (DisplayGroup group : configDef.getDisplayGroups()) {
                for (PropertyDef def : group.getPropertyDefs()) {
                    if (name.equals(def.getName())) {
                        return def;
                    }
                }
            }
        }
        throw new AssertionError(name + " has no property-def");
    }
}
