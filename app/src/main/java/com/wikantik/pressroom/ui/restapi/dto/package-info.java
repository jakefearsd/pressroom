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
 * Request and response views of the automation API, grouped by resource
 * ({@code *Dtos}). They carry values only; the rules that judge them live in
 * {@code ui.controllers}, shared with the admin screens.
 *
 * <p>In an update body a null field means "unchanged"; removing a value is the
 * explicit {@link com.wikantik.pressroom.ui.restapi.dto.ClearFields} list.
 */
package com.wikantik.pressroom.ui.restapi.dto;
