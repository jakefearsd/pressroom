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

/**
 * Per-account locks for a service that must check a limit, write and record a hit as one step per
 * account. There are a fixed number of them, shared by accounts that hash together: two such accounts
 * wait for each other's write, and there is no unbounded map of locks to clean up. Each service builds
 * its own, so one service's writes never wait on another's.
 */
public final class AccountLocks {

    private static final int STRIPES = 64;

    private final Object[] stripes = new Object[STRIPES];

    public AccountLocks() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Object();
        }
    }

    /** The lock to hold, with {@code synchronized}, around anything done as one step for this account. */
    public Object lockFor(String accountId) {
        return stripes[Math.floorMod(accountId.hashCode(), stripes.length)];
    }
}
