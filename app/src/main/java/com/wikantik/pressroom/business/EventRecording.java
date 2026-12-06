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

import org.slf4j.Logger;

import com.wikantik.pressroom.pojos.PressroomEvent;

/**
 * Records an analytics event on behalf of a request that has already done
 * its real work. Per {@link EventManager}'s contract an event insert must
 * never fail the request that produced it, so every failure is logged and
 * swallowed. (Callers that record inside their own transaction and do not
 * flush, such as the entry save, keep their own handling.)
 */
public final class EventRecording {

    private EventRecording() {
    }

    /**
     * Records {@code event} and flushes. Any failure is logged on
     * {@code log} at error level with {@code failureMessage} and the cause,
     * and is never rethrown.
     */
    public static void recordQuietly(Weblogger weblogger, PressroomEvent event,
            Logger log, String failureMessage) {
        try {
            weblogger.getEventManager().record(event);
            weblogger.flush();
        } catch (Exception ex) {
            log.error(failureMessage, ex);
        }
    }
}
