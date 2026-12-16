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

import java.util.Calendar;
import java.util.Date;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Day-period neighbours of a day archive: the links must cross midnight on the 24-hour clock. */
class WeblogEntriesPeriodPagerTest {
    private static final TimeZone NEW_YORK = TimeZone.getTimeZone("America/New_York");

    private static Calendar at(int day, int hour, int minute, int second) {
        Calendar cal = Calendar.getInstance(NEW_YORK);
        cal.clear();
        cal.set(2026, Calendar.DECEMBER, day, hour, minute, second);
        return cal;
    }

    @Test
    void theDayBeforeAnAfternoonEndsAtOneSecondToMidnight() {
        Date prev = WeblogEntriesPeriodPager.Period.DAY.prev(at(15, 15, 30, 0).getTime(), Calendar.getInstance(NEW_YORK));
        assertEquals(at(14, 23, 59, 59).getTime(), prev);
    }

    @Test
    void theDayAfterAnAfternoonStartsAtMidnight() {
        Date next = WeblogEntriesPeriodPager.Period.DAY.next(at(15, 15, 30, 0).getTime(), Calendar.getInstance(NEW_YORK));
        assertEquals(at(16, 0, 0, 0).getTime(), next);
    }
}
