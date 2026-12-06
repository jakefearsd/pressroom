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
 * Spring Boot wiring: the application class, the lifecycle bean that runs
 * Pressroom's startup and shutdown sequence, and the Java configuration that
 * replaced the former XML (security chains, servlet and filter registrations,
 * error pages, MVC, the MCP endpoint and reader sign-in).
 *
 * <p>Pressroom builds its own EntityManagerFactory and connections, so Boot's
 * JPA and DataSource auto-configuration is excluded. Ordering between beans
 * and the lifecycle matters here: the security beans exist before
 * {@code PressroomLifecycle.start()} runs, and business-tier beans are reached
 * through lazy providers rather than static locators.
 */
package com.wikantik.pressroom.boot;
