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
 * The discovery picker behind the front page, "more from the site" and
 * cross-blog suggestions: which entries and blogs may be offered to other blogs'
 * readers ({@code DiscoveryEligibility}), a popularity snapshot built from a
 * {@code TrafficSource}, and the fill of each section's slots (top ranked, then a
 * weighted random share).
 *
 * <p>The snapshot is immutable and swapped in whole, so readers never wait on a
 * refresh. Popularity comes from the local analytics snapshots and never calls
 * the analytics service. The selection and slot classes are pure.
 */
package com.wikantik.pressroom.business.discovery;
