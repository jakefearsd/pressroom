package com.wikantik.pressroom.ui.restapi.dto;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.wikantik.pressroom.business.related.RelatedRun;
import com.wikantik.pressroom.business.related.StoredPick;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.controllers.EntryFieldRules;
import com.wikantik.pressroom.ui.restapi.Paging;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The stored related-blog picks of one weblog's posts, as {@code GET /v1/weblogs/{handle}/related-posts}
 * answers them: nobody approves a link, so this is how they are inspected (spec 2026-12-17-related-blogs).
 */
public final class RelatedPostDtos {

    private RelatedPostDtos() {
    }

    /** One pick: a post of this weblog and a post of a related blog offered under it. */
    public record RelatedPost(
            @Schema(description = "The id of this weblog's post the pick is offered under.",
                    requiredMode = Schema.RequiredMode.REQUIRED) String entryId,
            @Schema(description = "That post's title, plain text.", requiredMode = Schema.RequiredMode.REQUIRED)
            String title,
            @Schema(description = "That post's anchor (its URL slug).", requiredMode = Schema.RequiredMode.REQUIRED)
            String anchor,
            @Schema(description = "The handle of the related blog the picked post belongs to.",
                    requiredMode = Schema.RequiredMode.REQUIRED) String relatedWeblog,
            @Schema(description = "The picked post's id.", requiredMode = Schema.RequiredMode.REQUIRED)
            String relatedEntryId,
            @Schema(description = "The picked post's title, plain text.", requiredMode = Schema.RequiredMode.REQUIRED)
            String relatedTitle,
            @Schema(description = "The picked post's absolute address.", requiredMode = Schema.RequiredMode.REQUIRED)
            String relatedUrl,
            @Schema(description = "Its place among this post's picks, 0 the best; a page shows the first two it "
                    + "may.", requiredMode = Schema.RequiredMode.REQUIRED) int position,
            @Schema(description = "How alike the two posts are, on the scale of the scorer that picked it.",
                    requiredMode = Schema.RequiredMode.REQUIRED) double score,
            @Schema(description = "The scorer that picked it, for example tfidf-1.",
                    requiredMode = Schema.RequiredMode.REQUIRED) String scorer) {
    }

    /**
     * How the last match that did work went; it is the site's, shared by every weblog. A match that finds
     * nothing changed since the last stored one stops early and records nothing.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RelatedMatchRun(
            @Schema(description = "NEVER (no match has run yet), OK (the last match stored its picks) or FAILED "
                    + "(the last match failed and the picks before it stand).",
                    allowableValues = {"NEVER", "OK", "FAILED"}, requiredMode = Schema.RequiredMode.REQUIRED)
            String state,
            @Schema(description = "When the last match that did work ended (stored picks or failed). A match "
                    + "that finds nothing changed since the last stored one records nothing, so this does not move "
                    + "with every scheduled run. Absent before the first.") Instant finished,
            @Schema(description = "The scorer it ran with; absent before the first.") String scorer,
            @Schema(description = "How many posts of the site it compared.",
                    requiredMode = Schema.RequiredMode.REQUIRED) int posts,
            @Schema(description = "How many picks the site holds since it ended.",
                    requiredMode = Schema.RequiredMode.REQUIRED) int links,
            @Schema(description = "Why it failed: present only when state is FAILED, and only to a site "
                    + "administrator (with a token, an ADMIN-role one), since it may carry the scorer's or the "
                    + "database's internals.") String error) {
    }

    /** A page of picks, with the last run. */
    public record RelatedPostPage(
            @Schema(description = Paging.ITEMS_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED)
            List<RelatedPost> items,
            @Schema(description = Paging.OFFSET_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED) int offset,
            @Schema(description = Paging.LIMIT_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED) int limit,
            @Schema(description = Paging.HAS_MORE_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED)
            boolean hasMore,
            @Schema(description = "How many picks are stored for this weblog's posts, across every page.",
                    requiredMode = Schema.RequiredMode.REQUIRED) int total,
            @Schema(description = "How the site's last match that did work went; one that found nothing changed "
                    + "records nothing.", requiredMode = Schema.RequiredMode.REQUIRED)
            RelatedMatchRun lastRun) {
    }

    /** A blog the weblog may name as related, as the settings form offers it. */
    public record RelatedBlogCandidate(
            @Schema(description = "The blog's handle: what relatedBlogs on the weblog's PATCH names.",
                    requiredMode = Schema.RequiredMode.REQUIRED) String handle,
            @Schema(description = "The blog's name, plain text.", requiredMode = Schema.RequiredMode.REQUIRED)
            String name) {
    }

    /** {@code pick} of {@code entry}, whose picked post is {@code match}, at {@code matchUrl}. */
    public static RelatedPost toView(StoredPick pick, WeblogEntry entry, WeblogEntry match, String matchUrl) {
        return new RelatedPost(entry.getId(), EntryFieldRules.plainTitle(entry.getTitle()), entry.getAnchor(),
                match.getWebsite().getHandle(), match.getId(), EntryFieldRules.plainTitle(match.getTitle()), matchUrl,
                pick.position(), pick.score(), pick.scorer());
    }

    /** {@code run}, with its failure reason only when {@code withError} (the caller is a site admin). */
    public static RelatedMatchRun toView(RelatedRun run, boolean withError) {
        return new RelatedMatchRun(run.state().name(), run.finished(), run.scorer(), run.posts(), run.links(),
                withError ? run.error() : null);
    }
}
