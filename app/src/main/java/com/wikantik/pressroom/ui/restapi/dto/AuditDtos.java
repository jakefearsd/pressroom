package com.wikantik.pressroom.ui.restapi.dto;

import com.wikantik.pressroom.ui.restapi.Paging;
import io.swagger.v3.oas.annotations.media.Schema;
import com.wikantik.pressroom.ui.controllers.EntryFieldRules;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import com.wikantik.pressroom.business.seo.EntrySeoChecks;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.WeblogEntry;

/**
 * Views for the SEO and media audit endpoints.
 *
 * <p>The media side genuinely shares its definition of "missing" with the
 * renderer and the admin UI's own marker: {@link MediaDtos#isAltTextMissing}
 * is called directly by both, keyed off {@code StringUtils.isBlank}.
 *
 * <p>The SEO side ({@link #gapsFor}) is NOT proven to match the renderer --
 * see that method's javadoc for the actual, checked relationship, which is
 * "deliberately stricter than," not "identical to."
 */
public final class AuditDtos {

    private AuditDtos() {
    }

    /** One entry's SEO gaps, and the fields an agent needs to go fix them. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SeoGap(String entryId, String anchor, String title, List<String> gaps) {
    }

    /**
     * {@code total} and {@code counts} describe every gappy entry the
     * search turned up; {@code entries} is only the requested page -- an
     * agent asking for totals does not have to page through everything to
     * get them. {@code offset}, {@code limit} (after the cap) and
     * {@code hasMore} are the paging members every list carries; it keeps
     * {@code entries} rather than {@code items} because it is a report.
     */
    public record SeoAudit(
            @Schema(description = "How many entries have a gap, across every page.") int total,
            @Schema(description = "Per gap code, how many entries have that gap, across every page; every code "
                    + "the audit can report is a key, zero or not.")
            Map<String, Integer> counts,
            @Schema(description = "This page of the entries with gaps.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<SeoGap> entries,
            @Schema(description = Paging.OFFSET_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED) int offset,
            @Schema(description = Paging.LIMIT_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED) int limit,
            @Schema(description = Paging.HAS_MORE_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED)
            boolean hasMore) {
    }

    /**
     * One {@link EntrySeoChecks.Finding} as the API writes it: {@code value}
     * and {@code limit} only where a length is involved, absent otherwise.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SeoFinding(String code, String severity, String message, Integer value, Integer limit) {
    }

    /** Every SEO finding for one entry, its body included ({@code audits seo_entry}). */
    public record SeoEntryAudit(String id, String anchor, String title, List<SeoFinding> findings) {
    }

    /**
     * {@code directoryName} is the owning directory's NAME, not its id --
     * deliberately named differently from {@code MediaDtos.MediaView
     * .directory}, which is an id, so the two media-shaped payloads in this
     * API cannot be confused by a client author skimming both schemas and
     * assuming a shared field name means shared semantics. An audit item is
     * a human/agent work-list entry, not a round-trippable write payload
     * (the fix goes through {@code mediaId} via {@code MediaApi.update}),
     * so the readable name is more useful here than an id the caller would
     * have to look up again. Null for a file not filed in any directory.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MediaGap(String mediaId, String name, String directoryName) {
    }

    public record MediaAudit(int missingAltText, List<MediaGap> items) {
    }

    /**
     * The SEO gaps for a single entry, in a stable order. Every text field
     * check is {@code StringUtils.isBlank} rather than {@code == null} --
     * whitespace is not a description, and this is deliberately the
     * STRICTER of the two possible rules.
     *
     * <p>Entries written through {@link EntryDtos#applyWrite} or the web
     * editor have these fields trimmed and a blank one stored as null, so the
     * renderer (whose {@code $utils.isNotEmpty} is {@code StringUtils.isNotEmpty},
     * not {@code isNotBlank}) and this audit agree for them. A value stored
     * before that, whitespace only, still differs: the renderer treats it as
     * present while this audit reports the gap. {@code isBlank} stays the
     * rule here.
     *
     * <p>The rules themselves live in {@link EntrySeoChecks#gaps}, the one
     * SEO rule set; this keeps the codes {@code audits seo} has always
     * reported, and the audit adds the length and duplicate checks beside them.
     *
     * <p>{@code noindex} is the one gap that is not a blank-string check: it
     * fires only when the entry is explicitly opted out of search,
     * {@code Boolean.TRUE.equals(...)} rather than a null check, since
     * {@code noindex} defaults to {@code Boolean.FALSE} and null must not be
     * mistaken for "opted out".
     */
    public static List<String> gapsFor(WeblogEntry entry) {
        return codes(EntrySeoChecks.gaps(entry));
    }

    public static SeoGap toSeoGap(WeblogEntry entry) {
        return seoGap(entry, gapsFor(entry));
    }

    /** An audit row: the entry's plain-text title and the gap codes already found for it. */
    public static SeoGap seoGap(WeblogEntry entry, List<String> gaps) {
        return new SeoGap(entry.getId(), entry.getAnchor(), EntryFieldRules.plainTitle(entry.getTitle()), gaps);
    }

    /** The findings' codes, in order: what {@code audits seo} lists as an entry's {@code gaps}. */
    public static List<String> codes(List<EntrySeoChecks.Finding> findings) {
        return findings.stream().map(EntrySeoChecks.Finding::code).toList();
    }

    public static SeoEntryAudit toSeoEntryAudit(WeblogEntry entry, List<EntrySeoChecks.Finding> findings) {
        return new SeoEntryAudit(entry.getId(), entry.getAnchor(), EntryFieldRules.plainTitle(entry.getTitle()), findings.stream()
                .map(f -> new SeoFinding(f.code(), f.severity().wire(), f.message(), f.value(), f.limit()))
                .toList());
    }

    public static MediaGap toMediaGap(MediaFile file) {
        MediaFileDirectory directory = file.getDirectory();
        return new MediaGap(file.getId(), file.getName(), directory == null ? null : directory.getName());
    }
}
