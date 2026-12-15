/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wikantik.pressroom.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/** The block message on the sign-in page is in every bundle, not only the English fallback. */
class LoginThrottledMessageTest {

    @Test
    void everyBundleCarriesTheSignInBlockedMessage() throws IOException {
        for (String suffix : List.of("", "_de", "_es", "_fr", "_ja", "_ko", "_ru", "_zh_CN")) {
            String name = "/ApplicationResources" + suffix + ".properties";
            Properties bundle = new Properties();
            try (InputStream in = getClass().getResourceAsStream(name)) {
                bundle.load(new java.io.InputStreamReader(in, StandardCharsets.ISO_8859_1));
            }
            assertTrue(bundle.containsKey("login.throttled"), name + " lacks login.throttled");
            assertEquals(false, bundle.getProperty("login.throttled").isBlank(), name);
        }
    }
}
