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

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Which pairs of stored coordinates count as a place on the earth.
 * Characterisation tests: written against working code, so they passed when first run.
 */
class GeoPointTest {

    @ParameterizedTest
    @CsvSource({"0, 0", "90, 180", "-90, -180", "48.8584, 2.2945"})
    void aPairWithinTheEarthsRangeIsAPoint(double lat, double lng) {
        assertEquals(Optional.of(new GeoPoint(lat, lng)), GeoPoint.of(lat, lng));
    }

    @ParameterizedTest
    @CsvSource({"90.0001, 0", "-90.0001, 0", "0, 180.0001", "0, -180.0001",
            "NaN, 0", "0, NaN", "Infinity, 0", "0, -Infinity"})
    void aPairOutOfRangeOrNotFiniteIsNoPoint(double lat, double lng) {
        assertEquals(Optional.empty(), GeoPoint.of(lat, lng));
    }

    @Test
    void halfAPairIsNoPoint() {
        assertEquals(Optional.empty(), GeoPoint.of(null, 2.0));
        assertEquals(Optional.empty(), GeoPoint.of(48.0, null));
        assertEquals(Optional.empty(), GeoPoint.of(null, null));
    }
}
