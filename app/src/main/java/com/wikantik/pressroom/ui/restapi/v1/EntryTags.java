package com.wikantik.pressroom.ui.restapi.v1;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ColumnLimits;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import com.wikantik.pressroom.util.Utilities;

/**
 * The tag list of an entry write: how long it may be, how it is joined into the entry's tag string, and
 * how it is applied. Shared by the entry and media writes, which take tags the same way.
 */
final class EntryTags {

    /**
     * The most distinct tags an entry may hold (production's most was 16 when
     * this was set). Unbounded, every tag is a row, an index document term
     * and a tag-cloud weight.
     */
    static final int MAX_TAGS = 30;

    private EntryTags() {
    }

    /**
     * The length guard is checked AFTER splitting the joined string on
     * {@link Utilities#TAG_SPLIT_CHARS} -- the same split {@code
     * WeblogEntry.setTagsAsString} performs internally -- rather than per
     * list element. A single list element can itself carry several
     * space/comma-separated tags whose COMBINED length exceeds the column
     * even though every tag actually stored (one row per split token) is
     * short; checking before the split measured the wrong thing and
     * over-rejected that case.
     */
    static void checkTags(List<String> tags) {
        if (tags == null) {
            return;
        }
        Set<String> distinct = new HashSet<>();
        for (String tag : Utilities.splitStringAsTags(joinTags(tags))) {
            ColumnLimits.requireMaxLength("tags", tag, ColumnLimits.TAG_NAME);
            // As setTagsAsString stores them, but lower-cased in the root
            // locale rather than the weblog's: the two differ only for a
            // dotless-i language, where this may count one tag fewer.
            String stored = Utilities.normalizeTag(tag, Locale.ROOT);
            if (!stored.isEmpty()) {
                distinct.add(stored);
            }
        }
        if (distinct.size() > MAX_TAGS) {
            throw ApiException.problemOnField("tags", ProblemCode.TAGS_TOO_MANY, Integer.toString(MAX_TAGS));
        }
    }

    /**
     * Tags go through the entry's own comma/space-tolerant tag-setting path
     * rather than being reimplemented here. Null (absent) leaves the
     * stored tags untouched; a non-null EMPTY list is a real instruction to
     * clear every tag, distinguishable from absence exactly as {@code
     * applyWrite} distinguishes them for every other field.
     */
    static void applyTags(WeblogEntry entry, List<String> tags) throws WebloggerException {
        if (tags != null) {
            entry.setTagsAsString(joinTags(tags));
        }
    }

    /** The tags as the entry's tag string; a JSON null is no tag ({@code String.join} would make it "null"). */
    static String joinTags(List<String> tags) {
        return tags.stream().filter(Objects::nonNull).collect(Collectors.joining(" "));
    }

}
