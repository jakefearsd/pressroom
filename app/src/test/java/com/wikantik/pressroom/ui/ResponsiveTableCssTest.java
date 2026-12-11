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
package com.wikantik.pressroom.ui;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A table in a {@code .table-responsive} scroller holds a {@code .visually-hidden} header (the revoke column of the
 * token list). That span is {@code position: absolute}, and with no positioned ancestor inside the scroller its
 * containing block lies outside it, so the scroller does not clip it: the span sits at the far end of the table and
 * the whole page scrolls sideways on a phone (the token list was 770px wide in a 390px window). Making the
 * scroller itself the containing block clips it. The browser suite cannot size a window in jsdom, so this pins the rule.
 */
class ResponsiveTableCssTest {

    @Test
    void theTableScrollerIsTheContainingBlockOfItsHiddenHeaders() throws IOException {
        String css = Files.readString(Paths.get("src/main/webapp/pressroom-ui/styles/pressroom.css"), StandardCharsets.UTF_8);
        assertTrue(Pattern.compile("\\.table-responsive\\s*\\{[^}]*position:\\s*relative").matcher(css).find(),
                "pressroom.css must give .table-responsive position: relative, or a .visually-hidden cell widens the page");
    }

    /**
     * The entry list keeps its dates ahead of the title, and the dates do not wrap, so at 375px the title sat past the
     * right edge of the scroller. A column marked {@code .hide-on-phone} drops out under the phone breakpoint.
     */
    @Test
    void aColumnMarkedHideOnPhoneIsHiddenOnANarrowScreen() throws IOException {
        String css = Files.readString(Paths.get("src/main/webapp/pressroom-ui/styles/pressroom.css"), StandardCharsets.UTF_8);
        assertTrue(Pattern.compile("@media\\s*\\(max-width:\\s*760px\\)\\s*\\{[^@]*?\\.hide-on-phone\\s*\\{\\s*display:\\s*none")
                        .matcher(css).find(),
                "pressroom.css must hide .hide-on-phone under max-width 760px, or the entry title is pushed off a phone screen");
    }
}
