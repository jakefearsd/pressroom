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

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.PressroomEvent;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** {@link EventRecording}: record, flush, and never fail the caller. */
class EventRecordingTest {

    private final Weblogger weblogger = mock(Weblogger.class);
    private final EventManager events = mock(EventManager.class);
    private final Logger log = mock(Logger.class);
    private final PressroomEvent event = new PressroomEvent();

    EventRecordingTest() {
        when(weblogger.getEventManager()).thenReturn(events);
    }

    @Test
    void recordsThenFlushes() throws Exception {
        EventRecording.recordQuietly(weblogger, event, log, "boom");

        var order = inOrder(events, weblogger);
        order.verify(events).record(event);
        order.verify(weblogger).flush();
        verifyNoInteractions(log);
    }

    @Test
    void aRecordFailureIsLoggedWithItsCauseAndSwallowed() throws Exception {
        WebloggerException failure = new WebloggerException("down");
        doThrow(failure).when(events).record(any());

        EventRecording.recordQuietly(weblogger, event, log, "boom");

        verify(log).error("boom", failure);
    }

    @Test
    void aFlushFailureIsLoggedAndSwallowed() throws Exception {
        WebloggerException failure = new WebloggerException("flush");
        doThrow(failure).when(weblogger).flush();

        EventRecording.recordQuietly(weblogger, event, log, "boom");

        verify(log).error("boom", failure);
    }
}
