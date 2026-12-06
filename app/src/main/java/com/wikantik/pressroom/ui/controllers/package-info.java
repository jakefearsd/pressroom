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

/**
 * Spring MVC controllers' shared rules and the authorization path: the admin and
 * public handlers, and the rule classes ({@code *Rules}, {@code Memberships},
 * {@code TokenOps}, ...) that the admin app's automation API shares so the two
 * surfaces cannot drift.
 *
 * <p>The one authorization path is {@link com.wikantik.pressroom.ui.controllers.PressroomHandlerInterceptor},
 * driven by each handler's {@link com.wikantik.pressroom.ui.controllers.UISecurityEnforced} declaration. It
 * vouches only for the action weblog, so every by-id lookup (entry, category,
 * template, page, media, comment, ...) goes through
 * {@link com.wikantik.pressroom.ui.controllers.WeblogOwnership}. Everything here that
 * can change a stored value takes its rules from one class, never a copy per surface.
 */
package com.wikantik.pressroom.ui.controllers;
