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
package com.wikantik.pressroom.business.jpa;

import java.util.Map;
import java.util.TreeMap;

import jakarta.persistence.TypedQuery;

/**
 * An A to Z index over a name. The queries it is used with compare the name in
 * upper case ({@code UPPER(name) LIKE ?1}), so the letter must be too.
 */
final class LetterIndex {

    private LetterIndex() {
    }

    /** The LIKE pattern for the names under {@code letter}, given in either case. */
    static String pattern(char letter) {
        return Character.toUpperCase(letter) + "%";
    }

    /**
     * How many names there are under each letter; a letter with none is there with zero.
     *
     * @param countByPattern counts the names that match its first parameter
     */
    static Map<String, Long> counts(TypedQuery<Long> countByPattern) {
        Map<String, Long> counts = new TreeMap<>();
        for (char letter = 'A'; letter <= 'Z'; letter++) {
            countByPattern.setParameter(1, pattern(letter));
            counts.put(String.valueOf(letter), countByPattern.getSingleResult());
        }
        return counts;
    }
}
