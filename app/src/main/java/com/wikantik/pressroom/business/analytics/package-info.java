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
 * Traffic analytics against an external service (Umami): registering each blog as
 * a website, reading its traffic into local snapshot tables, and answering the
 * traffic screens from those snapshots.
 *
 * <p>Only background threads talk to the service ({@code AnalyticsService}); a
 * request path reads the local snapshots and never waits on it. The cache
 * entities are plain objects mapped in {@code AnalyticsCache.orm.xml} and import
 * no business-tier type. Exceptions carry a status and a step, never a
 * credential or a response body.
 */
package com.wikantik.pressroom.business.analytics;
