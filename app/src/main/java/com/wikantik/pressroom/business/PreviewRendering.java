/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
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
 * Whether the current thread is rendering for the owner's preview on the main
 * address: the preview servlet's pages and the entry and page preview routes
 * the editor's preview pane shows. A render marked so may differ from the
 * published one where the main address cannot serve what a custom domain does
 * (a player's media URLs, {@code AvMarkup}), so it is never kept: {@code
 * EntryRenderer} neither reads nor writes its entry cache inside one, and the
 * page and feed caches belong to servlets a preview never passes through.
 *
 * <p>A thread-scoped flag rather than a parameter, because the shortcode
 * handlers that read it are reached through the shared expansion pipeline,
 * whose signature knows nothing of where its output is shown. Set only
 * through {@link #render}, which clears it however the render ends.
 */
public final class PreviewRendering {

    private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();

    /** A render that may throw. */
    @FunctionalInterface
    public interface Render<T, E extends Exception> {
        T get() throws E;
    }

    private PreviewRendering() {
    }

    /** Runs {@code body} as a render for the owner's preview; a nested call leaves the outer one marked. */
    public static <T, E extends Exception> T render(Render<T, E> body) throws E {
        if (active()) {
            return body.get();
        }
        ACTIVE.set(Boolean.TRUE);
        try {
            return body.get();
        } finally {
            ACTIVE.remove();
        }
    }

    /** True inside {@link #render} on this thread. */
    public static boolean active() {
        return ACTIVE.get() != null;
    }
}
