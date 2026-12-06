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
 * The {@code /api/mcp} endpoint: the MCP tool catalog derived from the
 * {@code /api/v1} routes, and the executor that turns one tool call into one
 * in-process API call. The forwarded call is decided by
 * {@code PressroomHandlerInterceptor} and {@code ApiScopeInterceptor} as a REST call is; a route is either a tool action or an exclusion with its reason.
 */
package com.wikantik.pressroom.ui.restapi.mcp;
