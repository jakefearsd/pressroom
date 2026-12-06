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
 * The {@code /api/v1} controllers, one per resource.
 *
 * <p>Permissions are declared per class through
 * {@link com.wikantik.pressroom.ui.controllers.UISecurityEnforced} and enforced
 * by {@code PressroomHandlerInterceptor}; a handler adds no permission check of
 * its own. Anything under {@code /v1/admin} carries
 * {@link com.wikantik.pressroom.ui.restapi.auth.AdminScoped}, and a route that
 * only the admin app's own login may call carries
 * {@link com.wikantik.pressroom.ui.restapi.auth.SessionOnly}. By-id lookups go
 * through {@code WeblogOwnership}, and anything the caller may not see answers 404.
 */
package com.wikantik.pressroom.ui.restapi.v1;
