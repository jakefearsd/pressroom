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
 * Web-tier plumbing shared by every request: the per-session
 * {@link com.wikantik.pressroom.ui.core.PressroomSession} and the cache that
 * tells when a login has lapsed, and {@link com.wikantik.pressroom.ui.core.PressroomContext}'s
 * few statics (servlet context, password encoder).
 *
 * <p>The session object stores only the user name, never a business-tier
 * reference, because it is serialised into the servlet session. Servlet filters,
 * Spring Security classes and menu support live in the sub-packages.
 */
package com.wikantik.pressroom.ui.core;
