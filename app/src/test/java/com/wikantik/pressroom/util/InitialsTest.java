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
package com.wikantik.pressroom.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The reader's initials in the "You" menu. */
class InitialsTest {

    @Test
    void firstAndLastWordsGiveTwoLetters() {
        assertEquals("AR", Initials.of("Ann Marie Reader"));
        assertEquals("JF", Initials.of("jake fear"));
        assertEquals("JF", Initials.of("  jake   fear  "));
    }

    @Test
    void oneWordGivesOneLetter() {
        assertEquals("J", Initials.of("jake"));
        assertEquals("É", Initials.of("élan"));
    }

    @Test
    void noNameGivesAQuestionMark() {
        assertEquals("?", Initials.of(null));
        assertEquals("?", Initials.of(""));
        assertEquals("?", Initials.of("   "));
    }

    @Test
    void aLetterOutsideTheBasicPlaneIsKeptWhole() {
        // U+10428 DESERET SMALL LETTER LONG I upper-cases to U+10400
        assertEquals("𐐀", Initials.of("𐐨ob"));
    }
}
