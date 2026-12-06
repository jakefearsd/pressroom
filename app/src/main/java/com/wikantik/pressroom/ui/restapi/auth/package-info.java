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
 * Who is calling the automation API and what that caller may do: the Bearer
 * token, Basic password and session filters, the {@link com.wikantik.pressroom.ui.restapi.auth.Caller}
 * kind, the token's weblog pin, throttling, and the
 * {@link com.wikantik.pressroom.ui.restapi.auth.AdminScoped} and
 * {@link com.wikantik.pressroom.ui.restapi.auth.SessionOnly} markers
 * {@code ApiScopeInterceptor} reads off the resolved handler, never off the
 * request URI.
 */
package com.wikantik.pressroom.ui.restapi.auth;
