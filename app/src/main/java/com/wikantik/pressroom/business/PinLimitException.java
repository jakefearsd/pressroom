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
package com.wikantik.pressroom.business;

import com.wikantik.pressroom.WebloggerException;

/**
 * A save would pin one more post than {@link EntryPins#MAX_PER_WEBLOG}.
 * Thrown by {@code saveWeblogEntry}, which counts the blog's pins again under
 * its pin lock: the editor's and the API's own check runs earlier, unlocked,
 * so two pins sent at once can both pass it.
 */
public class PinLimitException extends WebloggerException {

    private static final long serialVersionUID = 1L;

    public PinLimitException(String weblogHandle) {
        super("Weblog " + weblogHandle + " already has " + EntryPins.MAX_PER_WEBLOG + " pinned posts");
    }
}
