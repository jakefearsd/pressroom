package com.wikantik.pressroom.ui.restapi.v1;

import java.sql.Timestamp;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.EntryPins;
import com.wikantik.pressroom.business.PinLimitException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.controllers.ContributorRules;
import com.wikantik.pressroom.ui.controllers.EntryFieldRules;
import com.wikantik.pressroom.ui.controllers.EntryPinRules;
import com.wikantik.pressroom.ui.controllers.RuleViolation;
import com.wikantik.pressroom.ui.controllers.StrandChoice;
import com.wikantik.pressroom.ui.controllers.WeblogOwnership;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.FieldErrors;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import com.wikantik.pressroom.ui.restapi.RuleProblems;
import com.wikantik.pressroom.ui.restapi.dto.EntryDtos;

/**
 * The rules of an entry write, for one request: who may change which field, where the status
 * lands, which category, strand and anchor the write may name, and how the write is applied.
 * {@link EntriesWriteApi} reads the request, builds this for the weblog and the caller's
 * {@link WriterRights}, and asks it to {@link #check} a write before anything is applied and to
 * {@link #apply} it after. The order of the checks decides the order of the problems a caller
 * reads, so it does not change.
 */
final class EntryWriteRules {

    /**
     * What the caller may do beyond editing drafts.
     *
     * @param mayPublish whether they may publish and schedule (else a write lands at most in PENDING),
     *                   pin, join a strand and import an image
     * @param siteAdmin  whether they may pin to the main page
     */
    record WriterRights(boolean mayPublish, boolean siteAdmin) {
    }

    private final Weblogger weblogger;
    private final Weblog weblog;
    private final WriterRights rights;

    EntryWriteRules(Weblogger weblogger, Weblog weblog, WriterRights rights) {
        this.weblogger = weblogger;
        this.weblog = weblog;
        this.rights = rights;
    }

    /**
     * "Publish this now" -- an entry going to PUBLISHED with no pubTime
     * supplied -- must mean now, not a null that reaches
     * {@code JPAWeblogEntryManagerImpl.saveWeblogEntry}'s unconditional
     * {@code entry.getPubTime().after(...)} and NPEs. The retired JSP editor
     * carried this exact guard before every save; this kept it rather than
     * inventing a new rule. Applied to both create and update, after
     * {@code applyWrite} has had its chance to set an explicit pubTime and
     * before the manager is ever called.
     */
    private static void applyPublishNowDefault(WeblogEntry entry) {
        entry.stampPubTimeIfPublished(new Timestamp(System.currentTimeMillis()));
    }

    /**
     * The sibling of {@link #applyPublishNowDefault}: PUBLISHED with no
     * pubTime means "now" and gets one, but SCHEDULED with no pubTime has no
     * sensible default -- "schedule this for right now" is not what a caller
     * asking for SCHEDULED meant. Left alone, the entry would save with a
     * NULL pubtime and {@code ScheduledEntriesTask} (which promotes a
     * SCHEDULED entry once {@code pubtime <= now}) can never satisfy that
     * comparison against NULL, so the entry would stay SCHEDULED forever --
     * stuck, and invisible to every listing that does not explicitly ask for
     * that status. Checked after {@code applyWrite} has had its chance to set
     * an explicit pubTime, so an update that leaves a previously-set pubTime
     * untouched is never refused.
     */
    private static void requireScheduledHasPubTime(WeblogEntry entry) {
        if (entry.lacksScheduleTime()) {
            throw ApiException.problemOnField("pubTime", ProblemCode.PUBTIME_REQUIRED);
        }
    }

    /**
     * Every field check of a write, before anything is applied. The checks
     * run against a scratch copy of {@code entry} ({@link EntryDtos#scratchOf}),
     * so a refused write leaves the real entry exactly as it was, and the
     * import step that runs between checking and applying (it commits) can
     * never commit half a write. Problems land in {@code errors}.
     */
    void check(FieldErrors errors, WeblogEntry entry, EntryDtos.EntryWrite body, Set<String> cleared)
            throws WebloggerException {
        if (!rights.mayPublish()) {
            refusePublishersFields(entry, body, cleared);
        }
        if (!rights.siteAdmin()) {
            refuseSiteAdminsFields(entry, body);
        }
        WeblogEntry scratch = EntryDtos.scratchOf(entry);
        errors.check(() -> EntryDtos.applyWrite(scratch, body, weblog, cleared));
        holdToCeiling(scratch, rights.mayPublish());
        errors.check("category", () -> categoryFor(body.category()));
        errors.check("tags", () -> EntryTags.checkTags(body.tags()));
        applyPublishNowDefault(scratch);
        // A pubTime in the body either parsed or has its own error already.
        if (body.pubTime() == null) {
            errors.check("pubTime", () -> requireScheduledHasPubTime(scratch));
        }
        BaseApiController.checkImageId(weblogger, errors, weblog, "featuredImageId", body.featuredImageId(), entry.getFeaturedImageId());
        BaseApiController.checkImageId(weblogger, errors, weblog, "ogImageId", body.ogImageId(), entry.getOgImageId());
        if (Boolean.TRUE.equals(body.pinned()) && !entry.getPinned()) {
            errors.check("pinned", () -> requirePinRoom(entry.getPinned()));
        }
        errors.check("strand", () -> strandFor(entry, body.strand()));
    }

    /**
     * Pinning and strands are a publisher's: the editor shows neither to a
     * contributor, and keeps what is stored. Over the API a contributor's
     * write that would change either is refused, naming the field; one that
     * sends the stored value back (a view read and returned) changes nothing
     * and passes. So is asking to import an image ({@code featuredImageUrl},
     * {@code importExternalImages: true}): that adds media, which takes POST
     * on the JSP side, and the editor's save imports nothing; the import a
     * write gets without asking is a no-op for them instead
     * ({@link EntryImports#plan}). Thrown, not collected: it is a 403, not a
     * field problem, and it comes before anything is fetched.
     */
    private static void refusePublishersFields(WeblogEntry entry, EntryDtos.EntryWrite body, Set<String> cleared) {
        if (body.featuredImageUrl() != null) {
            throw ApiException.problemOnField("featuredImageUrl", ProblemCode.ENTRY_NEEDS_PUBLISH_RIGHTS,
                    "featuredImageUrl");
        }
        if (Boolean.TRUE.equals(body.importExternalImages())) {
            throw ApiException.problemOnField("importExternalImages", ProblemCode.ENTRY_NEEDS_PUBLISH_RIGHTS,
                    "importExternalImages");
        }
        if (body.pinned() != null && !body.pinned().equals(entry.getPinned())) {
            throw ApiException.problemOnField(EntryPinRules.PINNED, ProblemCode.ENTRY_NEEDS_PUBLISH_RIGHTS,
                    EntryPinRules.PINNED);
        }
        boolean joins = body.strand() != null && !body.strand().equals(entry.getStrandPageId());
        boolean leaves = cleared.contains("strand") && entry.getStrandPageId() != null;
        if (joins || leaves) {
            throw ApiException.problemOnField("strand", ProblemCode.ENTRY_NEEDS_PUBLISH_RIGHTS, "strand");
        }
    }

    /**
     * Pinning to the main page is a site administrator's, as in the editor, which shows the checkbox to no one
     * else and keeps what is stored. Over the API a write that would change it is refused, naming the field;
     * one that sends the stored value back (a view read and returned) changes nothing and passes.
     */
    private static void refuseSiteAdminsFields(WeblogEntry entry, EntryDtos.EntryWrite body) {
        if (body.pinnedToMain() != null && !body.pinnedToMain().equals(entry.getPinnedToMain())) {
            throw ApiException.problemOnField("pinnedToMain", ProblemCode.ENTRY_NEEDS_SITE_ADMIN, "pinnedToMain");
        }
    }

    /**
     * A write by someone without publish rights lands at most in PENDING
     * ({@link ContributorRules#ceiling}): asking for PUBLISHED or SCHEDULED
     * submits the entry for review, as the editor's Publish button does for
     * them. Applied after the write's own status, before the publish-now and
     * schedule checks read it.
     */
    private static void holdToCeiling(WeblogEntry entry, boolean mayPublish) {
        if (!mayPublish) {
            entry.setStatus(ContributorRules.ceiling(entry.getStatus()));
        }
    }

    /**
     * The strand page {@code strandId} names, for the entry to join as its
     * last part, or null when there is nothing to join: no strand sent, or
     * the one the entry is already in (re-sending it changes nothing, as in
     * the entry editor). Anything else must be one of this blog's strand
     * pages: another blog's page, an unknown id, a blank one and a plain page
     * are one 400 on {@code strand}. {@link WeblogOwnership#page} is the
     * ownership check, and a lookup that fails answers null, so it refuses.
     * Joining needs POST ({@link #refusePublishersFields}).
     */
    private WeblogPage strandFor(WeblogEntry entry, String strandId) {
        StrandChoice.Choice choice = StrandChoice.resolve(weblogger, weblog, entry, strandId);
        if (choice.violation() != null) {
            throw RuleProblems.problem(choice.violation(), true);
        }
        return choice.page();
    }

    /**
     * A new pin is refused once the blog has {@link EntryPins#MAX_PER_WEBLOG}
     * (the editor's rule, {@link EntryPinRules}). Pinning needs POST
     * ({@link #refusePublishersFields}), as publishing does.
     */
    private void requirePinRoom(boolean wasPinned) throws WebloggerException {
        RuleViolation full = EntryPinRules.roomProblem(weblogger.getWeblogEntryManager(), weblog, wasPinned, true);
        if (full != null) {
            throw RuleProblems.problem(full, true);
        }
    }

    /**
     * The save's own pin refusal: another pin committed between
     * {@link #requirePinRoom}'s unlocked count and this save. The same answer
     * as that check, which would have given it a moment later.
     */
    static ApiException pinLimit(PinLimitException full) {
        return ApiException.problemOnField(EntryPinRules.PINNED, ProblemCode.PINNED_TOO_MANY, full,
                Integer.toString(EntryPins.MAX_PER_WEBLOG));
    }

    /**
     * An entry left with no featured image gets the first picture its text
     * shows, as Blogger does (spec 2026-11-07, pictures by default), unless
     * this write cleared it: that is a caller saying "none".
     */
    void defaultFeaturedImage(WeblogEntry entry, Set<String> cleared, Set<String> importedNow) {
        if (StringUtils.isBlank(entry.getFeaturedImageId()) && !cleared.contains("featuredImageId")) {
            entry.setFeaturedImageId(WeblogOwnership.firstPublicImage(weblogger, weblog, entry.getText(), importedNow));
        }
    }

    /**
     * Applies a write {@link #check} passed. Each step repeats a check
     * that already passed on identical input, so none of them refuses here.
     */
    void apply(WeblogEntry entry, EntryDtos.EntryWrite body, Set<String> cleared) throws WebloggerException {
        EntryDtos.applyWrite(entry, body, weblog, cleared);
        holdToCeiling(entry, rights.mayPublish());
        WeblogCategory category = categoryFor(body.category());
        if (category != null) {
            entry.setCategory(category);
        }
        EntryTags.applyTags(entry, body.tags());
        WeblogPage strand = strandFor(entry, body.strand());
        if (strand != null) {
            // Appends, and from another strand moves: one strand per post.
            weblogger.getWeblogEntryManager().appendToStrand(entry, strand);
        }
        applyPublishNowDefault(entry);
        requireScheduledHasPubTime(entry);
    }

    /**
     * {@code title} and {@code text} are NOT NULL columns
     * (V002__baseline_schema.sql) and a brand-new WeblogEntry defaults both
     * to null, so an omitted one used to reach weblogger.flush() and die on
     * the constraint -- an opaque 500 from the generic handler. Checked only
     * on create: an existing entry already satisfies the constraint, and a
     * PATCH omitting either must leave the stored value alone per
     * applyWrite's "null means absent" contract, not suddenly demand one.
     */
    static void requireNotBlank(String field, String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.problemOnField(field, ProblemCode.FIELD_REQUIRED, field);
        }
    }

    static void requireAnchorForm(String anchor) {
        if (!EntryFieldRules.isValidAnchor(anchor)) {
            throw ApiException.problemOnField("anchor", ProblemCode.ANCHOR_INVALID,
                    Integer.toString(EntryFieldRules.ANCHOR_MAX_LENGTH));
        }
    }

    /**
     * A chosen anchor no entry of this weblog holds. A trashed entry still
     * holds its anchor -- it can be restored to the same permalink -- so the
     * message says how to free it. Not a field-format problem but a clash
     * with stored state, hence 409, reported only once every other field
     * passed: there is no point telling a caller about a clash in a write
     * that would be refused anyway.
     */
    void requireAnchorFree(String anchor) throws WebloggerException {
        WeblogEntry holder = weblogger.getWeblogEntryManager().getWeblogEntryByAnchor(weblog, anchor);
        if (holder == null) {
            return;
        }
        throw anchorConflict(anchor, holder.getStatus(), null);
    }

    static ApiException anchorConflict(String anchor, WeblogEntry.PubStatus holderStatus,
                                               Throwable cause) {
        return ApiException.problemOnField("anchor", holderStatus == WeblogEntry.PubStatus.TRASHED
                ? ProblemCode.ANCHOR_HELD_BY_TRASH : ProblemCode.ANCHOR_IN_USE, cause, anchor);
    }

    /**
     * The category named by {@code categoryName}, or null when the write
     * names none (absent leaves the entry's category untouched, per
     * {@code applyWrite}'s "null means absent" contract). {@code category}
     * names a category by NAME, matching {@code EntryDtos.EntryView.category}.
     * {@code getWeblogCategoryByName} is scoped to {@code weblog} in the
     * query itself, so an unknown name is simply absent -- there is no
     * separate ownership check to bypass. An unknown name is answered with
     * the weblog's names, so a caller can correct itself in one round trip
     * instead of listing categories before every write.
     */
    private WeblogCategory categoryFor(String categoryName) throws WebloggerException {
        if (categoryName == null) {
            return null;
        }
        String trimmed = categoryName.trim();
        if (trimmed.isBlank()) {
            throw ApiException.problemOnField("category", ProblemCode.FIELD_BLANK, "category");
        }
        WeblogCategory category = weblogger.getWeblogEntryManager().getWeblogCategoryByName(weblog, trimmed);
        if (category == null) {
            String names = weblogger.getWeblogEntryManager().getWeblogCategories(weblog).stream()
                    .map(WeblogCategory::getName)
                    .collect(Collectors.joining(", "));
            throw ApiException.problemOnField("category", ProblemCode.CATEGORY_UNKNOWN, categoryName, names);
        }
        return category;
    }

}
