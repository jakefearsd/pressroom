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

package com.wikantik.pressroom.ui.controllers.util;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;


/**
 * The locales and time zones a weblog or an account may pick: the one list the
 * settings forms offer and the one a submitted value is checked against, so the
 * form and the rule cannot disagree.
 */
public final class LocaleAndTimeZoneChoices {

    private LocaleAndTimeZoneChoices() {
    }

    private static final List<Locale> LOCALES;
    private static final List<String> TIME_ZONES;


    // load up the locales and time zones lists
    static {
        // build locales list
        // Read-only: shared by every settings page and every locale check.
        LOCALES = Arrays.stream(Locale.getAvailableLocales()).sorted(new LocaleComparator()).toList();

        // build time zones list
        TIME_ZONES = Arrays.stream(TimeZone.getAvailableIDs()).sorted().toList();
    }


    /** The locales offered, sorted by display name; read-only. */
    public static List<Locale> getLocales() {
        return LOCALES;
    }

    /** Whether {@code locale} (as {@code Locale.toString}, e.g. {@code en_US}) is one of the locales offered. */
    public static boolean offersLocale(String locale) {
        return locale != null && LOCALES.stream().anyMatch(offered -> offered.toString().equals(locale));
    }

    /** The time zone ids offered, sorted; read-only. */
    public static List<String> getTimeZones() {
        return TIME_ZONES;
    }

    /** Whether {@code timeZone} is one of the time zone ids offered. */
    public static boolean offersTimeZone(String timeZone) {
        return TIME_ZONES.contains(timeZone);
    }


    // special comparator for sorting LOCALES
    private static final class LocaleComparator implements Comparator<Locale> {
        @Override
        public int compare(Locale locale1, Locale locale2) {
            int compName = locale1.getDisplayName().compareTo(locale2.getDisplayName());
            if (compName == 0) {
                return locale1.toString().compareTo(locale2.toString());
            }
            return compName;
        }
    }

}
