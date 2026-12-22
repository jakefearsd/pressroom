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

import java.util.List;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.GlobalPermission;

/**
 * Whether a signed-in account may still comment or keep reader state. The session's {@code User} can be
 * stale, so both questions are asked of the account as stored now: one disabled since sign-in is refused.
 */
public final class CommentingAccounts {

    private CommentingAccounts() {
        // static use only
    }

    /** The account as stored now, enabled or not; null when it no longer exists. */
    public static User current(UserManager users, User user) throws WebloggerException {
        return user.getUserName() == null ? null : users.getUserByUserName(user.getUserName(), null);
    }

    /** Whether {@code current} (as returned by {@link #current}) exists and is enabled. */
    public static boolean isEnabled(User current) {
        return current != null && Boolean.TRUE.equals(current.getEnabled());
    }

    /** Whether the account holds the global {@code comment} action, which readers, authors and admins all hold. */
    public static boolean holdsCommentAction(UserManager users, User current) throws WebloggerException {
        return users.checkPermission(new GlobalPermission(List.of(GlobalPermission.COMMENT)), current);
    }
}
