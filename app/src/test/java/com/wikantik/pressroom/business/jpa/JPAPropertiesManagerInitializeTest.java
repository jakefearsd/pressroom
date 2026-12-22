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

import org.junit.jupiter.api.Test;

import jakarta.persistence.PersistenceException;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Settings that cannot be read stop the start: the failure is unchecked, so no caller logs it and carries
 * on (see {@code PressroomLifecycleTest}). A characterisation test: it passed when written.
 */
class JPAPropertiesManagerInitializeTest {

    @Test
    void unreadableSettingsAreAnUncheckedFailure() {
        JPAPersistenceStrategy strategy = mock(JPAPersistenceStrategy.class);
        PersistenceException down = new PersistenceException("no such table");
        when(strategy.getEntityManager(true)).thenThrow(down);
        JPAPropertiesManagerImpl manager = new JPAPropertiesManagerImpl(strategy);

        assertSame(down, assertThrows(IllegalStateException.class, manager::initialize).getCause());
    }
}
