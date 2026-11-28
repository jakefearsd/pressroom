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
package com.wikantik.pressroom.business.shortcodes;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;

/**
 * The skeleton of a container block whose body is a list of child tags
 * ({@code [features]} of {@code [feature]}, {@code [cards]} of
 * {@code [card]}, {@code [timeline]} of {@code [event]}). A subclass names
 * its wrapper's class and renders one child; parsing, the failure rule and
 * the HTML-block wrapping live here once.
 *
 * <p>The block renders only when its body is one or more well-formed
 * children ({@link BlockChildren#parse}) and every child renders: an
 * invalid list, no children, or any child that {@link #renderChild} refuses
 * returns null, so the expander leaves the author's text as written instead
 * of rendering half a block.
 */
abstract class ChildListShortcode implements ShortcodeHandler {

    private final String name;
    private final String childName;

    /**
     * @param name      the registered tag name
     * @param childName the child tag, not registered: parsed out of the body
     */
    ChildListShortcode(String name, String childName) {
        this.name = name;
        this.childName = childName;
    }

    @Override
    public final String getName() {
        return name;
    }

    /** The wrapper element, {@code div} unless the list is an ordered one. */
    String wrapperTag() {
        return "div";
    }

    /** The wrapper's class, from the container's attributes. */
    abstract String wrapperClass(Map<String, String> attributes);

    /**
     * One child's markup, built through {@link BlockMarkup}, or null when
     * the child is malformed (a required attribute missing), which leaves
     * the whole block as written. Report foreign or failed reads to
     * {@code reads}.
     */
    abstract String renderChild(BlockChildren.Child child, Map<String, String> parentAttributes,
                                ShortcodeContext content, ShortcodeReads reads);

    @Override
    public final String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return render(attributes, body, content, ShortcodeReads.IGNORED);
    }

    @Override
    public final String render(Map<String, String> attributes, String body, ShortcodeContext content,
                               ShortcodeReads reads) {
        Optional<List<BlockChildren.Child>> children = BlockChildren.parse(body, childName);
        if (children.isEmpty() || children.get().isEmpty()) {
            return null;
        }
        StringJoiner joined = new StringJoiner("\n");
        for (BlockChildren.Child child : children.get()) {
            String html = renderChild(child, attributes, content, reads);
            if (html == null) {
                return null;
            }
            joined.add(html);
        }
        return BlockMarkup.finish(BlockMarkup.tag(wrapperTag(), wrapperClass(attributes), joined.toString()));
    }
}
