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
package com.wikantik.pressroom.business.fetch;

import java.time.Duration;

/**
 * A {@link RemoteImageFetcher} for tests outside this package that fetch from a server on the
 * loopback address: every address and port allowed, the other rules (redirects, size cap,
 * deadline) as in production. The policy constructor stays package-private; this is test code.
 */
public final class LocalFetchers {

    private LocalFetchers() {
    }

    /** A fetcher that may reach {@code 127.0.0.1} on any port; close it after use. */
    public static RemoteImageFetcher anyAddress() {
        return new RemoteImageFetcher(new RemoteImageFetcher.Policy(a -> true, true, Duration.ofSeconds(2),
                Duration.ofSeconds(10), 3));
    }
}
