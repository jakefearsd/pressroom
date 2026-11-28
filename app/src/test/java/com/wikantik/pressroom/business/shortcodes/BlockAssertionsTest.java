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
package com.wikantik.pressroom.business.shortcodes;

import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;

import static org.junit.jupiter.api.Assertions.assertThrows;

/** The sanitizer check the block tests lean on fails when the sanitizer takes anything away. */
class BlockAssertionsTest {

    @Test
    void aDroppedAttributeFails() {
        assertThrows(AssertionFailedError.class,
                () -> BlockAssertions.assertSurvivesSanitizer("<span class=\"pb-icon\" aria-hidden=\"true\"></span>"));
    }

    @Test
    void aDroppedElementFails() {
        assertThrows(AssertionFailedError.class,
                () -> BlockAssertions.assertSurvivesSanitizer("<section class=\"pb-x\"><p>a</p></section>"));
    }

    @Test
    void changedTextFails() {
        assertThrows(AssertionFailedError.class,
                () -> BlockAssertions.assertSurvivesSanitizer("<p>a <script>x</script>b</p>"));
    }

    @Test
    void emptyCommentsAndSpellingDifferencesPass() {
        BlockAssertions.assertSurvivesSanitizer("<div class='pb-x'>\n<!---->\n<img src=\"/a.png\" alt=\"a &quot;b&quot;\"/>"
                + "\n<p>Tom & Jerry</p></div>");
    }
}
