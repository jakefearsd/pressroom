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
package com.wikantik.pressroom.ui.rendering.model;

import java.util.List;

import com.wikantik.pressroom.ui.rendering.model.PageModel.MenuLink;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link MenuLink}'s JavaBean contract for the nav dropdown (Velocity does not
 * see record accessors): a link built the old way has no children and is not a
 * current section; one built with a dropdown reports both.
 */
class MenuLinkChildrenTest {

    @Test
    void aLinkWithoutADropdownHasNoChildrenAndIsNoSection() {
        MenuLink link = new MenuLink("About", "/about", true, false);

        assertEquals(List.of(), link.getChildren());
        assertFalse(link.isCurrentSection());
        assertTrue(link.isCurrent());
    }

    @Test
    void aLinkWithADropdownReportsItsChildrenAndItsSection() {
        MenuLink child = new MenuLink("Weddings", "/services/weddings", true, false);
        MenuLink link = new MenuLink("Services", "/services", false, false, List.of(child), true);

        assertEquals(List.of(child), link.getChildren());
        assertTrue(link.isCurrentSection());
        assertFalse(link.isCurrent());
    }
}
