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

/**
 * A point on the earth, in decimal degrees: latitude within +-90 and longitude within +-180, both finite.
 * What an entry's own coordinates must be before a page tells a search engine or a map about them.
 */
public record GeoPoint(double lat, double lng) {

    /** The point, or empty when either value is missing, not a finite number, or out of range. */
    public static Optional<GeoPoint> of(Double lat, Double lng) {
        if (lat == null || lng == null
                || !Double.isFinite(lat) || !Double.isFinite(lng)
                || Math.abs(lat) > 90 || Math.abs(lng) > 180) {
            return Optional.empty();
        }
        return Optional.of(new GeoPoint(lat, lng));
    }
}
