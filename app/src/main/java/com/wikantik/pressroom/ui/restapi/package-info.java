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
 * The automation API's cross-cutting machinery: the RFC 9457 problem model
 * ({@link com.wikantik.pressroom.ui.restapi.ApiProblem}, {@link com.wikantik.pressroom.ui.restapi.ProblemCode},
 * {@link com.wikantik.pressroom.ui.restapi.ApiExceptionHandler}), paging, the request body cap, and the
 * sub-packages for the routes ({@code v1}), their views ({@code dto}), caller
 * identification and scopes ({@code auth}) and the MCP tool surface ({@code mcp}).
 *
 * <p>Every refusal is {@code application/problem+json} with a {@code code}
 * a client branches on. A resource the caller may not see is 404, never 403
 * (a member below the required level on a weblog they may see stays 403).
 */
package com.wikantik.pressroom.ui.restapi;
