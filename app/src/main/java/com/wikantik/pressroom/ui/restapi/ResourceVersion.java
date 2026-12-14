package com.wikantik.pressroom.ui.restapi;

import com.wikantik.pressroom.business.ContentHashes;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * The {@code version} a whole-object resource (a weblog's settings, its menu, a template, the stylesheet)
 * answers, and the {@code expectedVersion} its write may send back (admin UI robustness wave, 3.3). A version
 * is an opaque, server-computed SHA-256 of exactly the fields that resource's write replaces, so it moves
 * when those change and for no other reason (a weblog's version does not follow {@code lastModified}, which
 * every publish moves). Clients treat it as a token: they never build one and never read it.
 *
 * <p>The parts are length-prefixed, so no two different field lists hash alike, and a {@code null} part is
 * not an empty one.
 */
public final class ResourceVersion {

    private ResourceVersion() {
    }

    /** The version of these field values, in a fixed order; lower-case hex. */
    public static String of(Object... parts) {
        StringBuilder canonical = new StringBuilder();
        for (Object part : parts) {
            if (part == null) {
                canonical.append("-;");
            } else {
                String text = Objects.toString(part);
                canonical.append(text.length()).append(':').append(text).append(';');
            }
        }
        return ContentHashes.sha256Hex(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Refuses a write whose {@code expectedVersion}, when sent, is not {@code current}: someone changed the
     * resource after the caller read it. Omitted, the write goes ahead as it always did. A value that is not
     * a version is simply not the current one, so it is the same 409, never a 400.
     *
     * @param code the resource's {@code *.changed} code
     */
    public static void require(String expected, String current, ProblemCode code) {
        if (expected != null && !expected.equals(current)) {
            throw ApiException.versionChanged(code, current);
        }
    }
}
