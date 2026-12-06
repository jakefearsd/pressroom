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
package com.wikantik.pressroom.pojos;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** {@link PressroomEvent#of}: a fresh event for a weblog and type, nothing else set. */
class PressroomEventFactoryTest {

    @Test
    void ofSetsWeblogAndTypeAndLeavesTheRestEmpty() {
        Weblog weblog = new Weblog();
        PressroomEvent event = PressroomEvent.of(weblog, PressroomEvent.EventType.FORM_SUBMITTED);

        assertSame(weblog, event.getWeblog());
        assertEquals(PressroomEvent.EventType.FORM_SUBMITTED, event.getEventType());
        assertNotNull(event.getId(), "a new id is generated as for any new event");
        assertNull(event.getEntryAnchor());
        assertNull(event.getPageSlug());
        assertNull(event.getOccurredAt());
    }
}
