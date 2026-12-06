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
package com.wikantik.pressroom.ui.rendering.pagers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The page-request factory takes the request's own fields, and a different anchor changes only the anchor. */
class EntriesPagerArgsTest {

    @Test
    void ofTakesTheRequestsFieldsAndWithEntryAnchorChangesOnlyTheAnchor() {
        URLStrategy urls = mock(URLStrategy.class);
        Weblogger weblogger = mock(Weblogger.class);
        Weblog weblog = new Weblog();
        WeblogPageRequest request = mock(WeblogPageRequest.class);
        when(request.getLocale()).thenReturn("en_US");
        when(request.getWeblogPageName()).thenReturn("page");
        when(request.getWeblogAnchor()).thenReturn("anchor");
        when(request.getWeblogDate()).thenReturn("20240102");
        when(request.getPageNum()).thenReturn(3);

        EntriesPagerArgs args = EntriesPagerArgs.of(urls, weblogger, weblog, request, "Java", List.of("t"));

        assertEquals(new EntriesPagerArgs(urls, weblogger, weblog, "en_US", "page", "anchor", "20240102",
                "Java", List.of("t"), 3), args);
        EntriesPagerArgs moved = args.withEntryAnchor("other");
        assertEquals("other", moved.entryAnchor());
        assertSame(args.weblog(), moved.weblog());
        assertEquals(args.page(), moved.page());
        assertEquals(args.tags(), moved.tags());
    }
}
