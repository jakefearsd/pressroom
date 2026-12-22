package com.wikantik.pressroom.ui.restapi.v1;

import io.swagger.v3.oas.annotations.Operation;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.AnchorTakenException;
import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.PinLimitException;
import com.wikantik.pressroom.business.PreviewRendering;
import com.wikantik.pressroom.business.SourceMarks;
import com.wikantik.pressroom.business.fetch.RemoteImageFetcher;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntryRevision;
import com.wikantik.pressroom.ui.controllers.ContributorRules;
import com.wikantik.pressroom.ui.controllers.EntryDeletion;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ColumnLimits;
import com.wikantik.pressroom.ui.restapi.FieldErrors;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import com.wikantik.pressroom.ui.restapi.dto.EntryDtos;
import com.wikantik.pressroom.ui.restapi.dto.RevisionDtos;
import com.wikantik.pressroom.util.MailUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Entry writes, as the JSP entry editor makes them. A separate {@code
 * @RestController} from {@link EntriesApi} on the same {@code
 * /v1/weblogs/{handle}/entries} path because reads and writes have different
 * tags and token ceilings; Spring MVC resolves by method plus path, so GET
 * reaches {@link EntriesApi} and POST/PATCH/DELETE reach this controller.
 *
 * <p><b>Who may write</b> (spec 2026-11-21 owner decisions): the
 * editor's level, {@code EDIT_DRAFT}, which {@code PressroomHandlerInterceptor}
 * enforces like every declared permission, with a POST- or ADMIN-role token
 * ({@code ApiScopeInterceptor}). A caller without {@code POST} on the weblog
 * -- a contributor -- is then held here to the editor's rules, through
 * {@link ContributorRules}: a publish or a schedule is submitted for review
 * (PENDING, as the editor's Publish button does for them); an update, a trash,
 * or a revision restore or keep needs an entry that is their own draft or
 * pending entry ({@code entry.notChangeable}, 403); and pinning or a strand
 * stays a publisher's ({@code entry.needsPublishRights}, 403), as does importing
 * an image (no default import for them: external images stay linked). Preview renders
 * text and changes nothing, so it needs only the entry's weblog, as the
 * editor's preview does. Restore and delete-forever take {@code POST}, as the
 * Trash page does, so they live in {@link EntriesTrashApi}: the declared
 * permission is per controller.
 *
 * <p>The routes that return an entry take {@code fields} ({@link
 * EntryFields}), so their Java return type is {@code Object}; each one's
 * {@code @ApiResponse} keeps openapi.json naming the view a caller gets
 * without it.
 */
@Tag(name = "Entry writes", description = "Writing entries: create, update, trash, preview, and restore or keep "
        + "a revision. A member without publish rights writes drafts: a publish is submitted for review.")
@RestController
@RequestMapping("/v1/weblogs/{handle}/entries")
public class EntriesWriteApi extends BaseApiController implements UISecurityEnforced {

    private static final Logger log = LoggerFactory.getLogger(EntriesWriteApi.class);

    @Autowired
    RemoteImageFetcher imageFetcher;

    /** The import step's budget is measured on this; a test replaces it. */
    Clock clock = Clock.systemUTC();

    @Operation(operationId = "entriesCreate")
    @PostMapping("")
    @ApiResponse(responseCode = "201", content = @Content(schema = @Schema(implementation = EntryDtos.EntryView.class)))
    public ResponseEntity<Object> create(
            HttpServletRequest request, @RequestBody EntryDtos.EntryWrite body,
            @Parameter(description = EntryFields.DESCRIPTION)
            @RequestParam(value = "fields", required = false) List<String> fields) throws WebloggerException {
        Weblog weblog = requireActionWeblog(request);
        User user = requireAuthenticatedUser(request);
        boolean mayPublish = mayPublish(weblog, user);
        EntryWriteRules rules = new EntryWriteRules(weblogger, weblog, new EntryWriteRules.WriterRights(
                mayPublish, ContributorRules.isSiteAdmin(weblogger.getUserManager(), user)));

        if (body.clear() != null && !body.clear().isEmpty()) {
            throw ApiException.problemOnField("clear", ProblemCode.FIELD_UPDATE_ONLY, "clear");
        }
        WeblogEntry entry = new WeblogEntry();
        entry.setWebsite(weblog);
        entry.setCreatorUserName(user.getUserName());

        FieldErrors errors = new FieldErrors();
        EntryFields shown = EntryFields.of(fields, errors);
        errors.check("title", () -> EntryWriteRules.requireNotBlank("title", body.title()));
        errors.check("text", () -> EntryWriteRules.requireNotBlank("text", body.text()));
        refuseUpdateOnlyFields(errors, body);
        if (body.anchor() != null) {
            errors.check("anchor", () -> EntryWriteRules.requireAnchorForm(body.anchor()));
        }
        rules.check(errors, entry, body, Set.of());
        EntryImports imports = new EntryImports(weblogger, imageFetcher, clock);
        EntryImports.Plan importPlan = imports.plan(errors, weblog, body, Set.of(), null, mayPublish);
        errors.throwIfAny();

        if (body.anchor() != null) {
            rules.requireAnchorFree(body.anchor());
        }
        EntryDtos.EntryWrite effective = imports.run(importPlan, weblog, body);
        if (body.anchor() != null) {
            // Again, immediately before the save: the import step can take a
            // minute, and a client that timed out may have retried meanwhile.
            rules.requireAnchorFree(body.anchor());
            // saveWeblogEntry generates an anchor only when none is set
            entry.setAnchor(body.anchor());
        }
        rules.apply(entry, effective, Set.of());
        rules.defaultFeaturedImage(entry, Set.of(), imports.importedIds());
        // No explicit category fallback needed here:
        // JPAWeblogEntryManagerImpl.saveWeblogEntry already defaults a
        // categoryless entry to the weblog's first category -- the same
        // fallback CategoriesApi.delete relies on to guarantee at least one
        // category always exists.
        try {
            // Those checks are unlocked, so two creates choosing one anchor
            // can both pass them. The save checks again under the weblog's
            // anchor lock, held until the commit below, and refuses the loser.
            weblogger.getWeblogEntryManager().saveWeblogEntry(entry);
        } catch (AnchorTakenException taken) {
            throw EntryWriteRules.anchorConflict(taken.getAnchor(), taken.getHolderStatus(), taken);
        } catch (PinLimitException full) {
            throw EntryWriteRules.pinLimit(full);
        }
        weblogger.flush();
        notifyReviewers(entry, null);

        URI location = ServletUriComponentsBuilder.fromRequestUri(request)
                .path("/{id}")
                .buildAndExpand(entry.getId())
                .toUri();
        return ResponseEntity.created(location).body(shown.project(EntryDtos.toView(entry, permalink(entry))));
    }

    @Operation(operationId = "entriesUpdate")
    @PatchMapping("/{id}")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = EntryDtos.EntryView.class)))
    public Object update(
            HttpServletRequest request, @PathVariable("id") String id,
            @RequestBody EntryDtos.EntryWrite sent,
            @Parameter(description = EntryFields.DESCRIPTION)
            @RequestParam(value = "fields", required = false) List<String> fields) throws WebloggerException {
        Weblog weblog = requireActionWeblog(request);
        // requireLiveEntry, not requireEntry: a trashed entry's id here
        // would otherwise reach saveWeblogEntry directly, resurrecting it
        // (to DRAFT or straight to PUBLISHED) by a side door that bypasses
        // restore's DRAFT-only rule entirely. See requireLiveEntry's javadoc.
        WeblogEntry entry = requireLiveEntry(request, id);
        boolean mayPublish = requireChangeable(request, entry);
        EntryWriteRules rules = new EntryWriteRules(weblogger, weblog, new EntryWriteRules.WriterRights(
                mayPublish, ContributorRules.isSiteAdmin(weblogger.getUserManager(), requireAuthenticatedUser(request))));
        // Before every other check, and so before the import step can fetch:
        // a caller whose view of the text is stale learns that first.
        entryContent().requireUnchanged(entry, sent.expectedContentHash());
        String read = entry.getText();
        WeblogEntry.PubStatus before = entry.getStatus();

        FieldErrors errors = new FieldErrors();
        EntryFields shown = EntryFields.of(fields, errors);
        // A blank note says nothing, so it is no note.
        String revisionNote = StringUtils.trimToNull(sent.revisionNote());
        errors.check("revisionNote", () -> ColumnLimits.requireMaxLength(
                "revisionNote", revisionNote, ColumnLimits.REVISION_NOTE));
        // From here on edits are text: what they make of the stored text is
        // checked, imported and saved exactly as though it had been sent.
        EntryDtos.EntryWrite body = EntryEdits.sent(sent.edits())
                ? sent.withText(EntryEdits.resolve(errors, sent.text(), sent.edits(), entry.getText()))
                : sent;
        Set<String> cleared = new HashSet<>();
        errors.check("clear", () -> cleared.addAll(EntryDtos.ENTRY_CLEAR.validate(body.clear(), body)));
        if (body.anchor() != null && !body.anchor().equals(entry.getAnchor())) {
            errors.add("anchor", ProblemCode.ANCHOR_IMMUTABLE);
        }
        rules.check(errors, entry, body, cleared);
        EntryImports imports = new EntryImports(weblogger, imageFetcher, clock);
        EntryImports.Plan importPlan = imports.plan(errors, weblog, body, cleared, entry.getText(), mayPublish);
        errors.throwIfAny();

        // The import step commits each image it stores; nothing has been
        // applied to the managed entry yet, so nothing of the write goes with it.
        EntryDtos.EntryWrite effective = imports.run(importPlan, weblog, body);
        if (sent.expectedContentHash() != null || EntryEdits.sent(sent.edits())) {
            entryContent().requireUnchangedUnderLock(entry, read);
        }
        rules.apply(entry, effective, cleared);
        rules.defaultFeaturedImage(entry, cleared, imports.importedIds());
        // The token's user made this save, so a revision it leaves names them,
        // and carries the note when one was sent.
        try {
            // The pin check above is unlocked; the save repeats it under the weblog's pin lock.
            weblogger.getWeblogEntryManager().saveWeblogEntry(entry, requireAuthenticatedUser(request), revisionNote);
        } catch (PinLimitException full) {
            throw EntryWriteRules.pinLimit(full);
        }
        weblogger.flush();
        notifyReviewers(entry, before);

        return shown.project(EntryDtos.toView(entry, permalink(entry)));
    }

    /**
     * The editor's pending-review notice, for a write that submitted the
     * entry for review: it is pending now and was not before ({@code before}
     * is null for a create). A change to an entry already waiting is not a
     * second submission, so the reviewers hear once, not on every PATCH.
     * The save has committed, so a notice that cannot be sent is logged
     * rather than failing a write that did succeed.
     */
    private void notifyReviewers(WeblogEntry entry, WeblogEntry.PubStatus before) {
        if (before == WeblogEntry.PubStatus.PENDING) {
            return;
        }
        try {
            MailUtil.sendPendingEntryNoticeIfDue(weblogger, entry);
        } catch (WebloggerException e) {
            log.error("Pending notice for entry {} not sent", entry.getId(), e);
        }
    }

    /** Whether {@code user} may publish on {@code weblog}; a check that fails is a no ({@link ContributorRules}). */
    private boolean mayPublish(Weblog weblog, User user) {
        return ContributorRules.mayPublish(weblogger.getUserManager(), weblog, user);
    }

    /**
     * Refuses a change to {@code entry} that {@link ContributorRules#mayChange}
     * does not allow: someone without publish rights changes only their own
     * drafts and pending entries. The caller may read the entry
     * ({@link EntriesApi} takes EDIT_DRAFT), so answering like an unknown id
     * would hide nothing, and the answer says why: a 403
     * {@code entry.notChangeable}.
     *
     * @return whether the caller may publish, for the write's status ceiling
     */
    private boolean requireChangeable(HttpServletRequest request, WeblogEntry entry) {
        User user = requireAuthenticatedUser(request);
        boolean mayPublish = mayPublish(requireActionWeblog(request), user);
        if (!mayPublish && !ContributorRules.mayChange(entry, user)) {
            throw ApiException.problem(ProblemCode.ENTRY_NOT_CHANGEABLE);
        }
        return mayPublish;
    }

    /**
     * Puts a revision's title, summary and text back, as the editor's Restore
     * does (spec 2026-10-24, section 5): through the ordinary save, so the
     * state it replaces becomes a revision of its own, credited to the
     * token's user. A restore is therefore undone by restoring that revision.
     * Refused as an update is: a trashed entry is a 409 (restore it from the
     * trash first), and an {@code expectedContentHash} that is not the stored
     * text's is the 409 {@code entry-changed}, with nothing saved. Another
     * entry's revision is the 404 an unknown id gets.
     */
    @Operation(operationId = "entriesRestoreRevision")
    @PostMapping("/{id}/revisions/{revisionId}/restore")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = EntryDtos.EntryView.class)))
    public Object restoreRevision(
            HttpServletRequest request, @PathVariable("id") String id,
            @PathVariable("revisionId") String revisionId,
            @RequestBody(required = false) RevisionDtos.RevisionRestore body,
            @Parameter(description = EntryFields.DESCRIPTION)
            @RequestParam(value = "fields", required = false) List<String> fields) throws WebloggerException {
        WeblogEntry entry = requireLiveEntry(request, id);
        requireChangeable(request, entry);
        WeblogEntryRevision revision = entryContent().requireRevision(entry, revisionId);
        EntryFields shown = EntryFields.of(fields);
        // The manager's restore, not a plain save: a restore is never
        // coalesced, so what it replaces always becomes a revision.
        entryContent().restoreChecked(entry, revision, body == null ? null : body.expectedContentHash(),
                requireAuthenticatedUser(request));
        weblogger.flush();

        return shown.project(EntryDtos.toView(entry, permalink(entry)));
    }

    /**
     * Marks a revision as kept: exempt from the per-entry count, the age
     * limit and the site-wide ceiling until it is released. At most ten per
     * entry; an eleventh is a 409.
     */
    @Operation(operationId = "entriesKeepRevision")
    @PostMapping("/{id}/revisions/{revisionId}/keep")
    public RevisionDtos.RevisionSummary keepRevision(
            HttpServletRequest request, @PathVariable("id") String id,
            @PathVariable("revisionId") String revisionId) throws WebloggerException {
        return markKept(request, id, revisionId, true);
    }

    /** Releases a kept revision to the ordinary retention rules; nothing is removed by the call itself. */
    @Operation(operationId = "entriesUnkeepRevision")
    @PostMapping("/{id}/revisions/{revisionId}/unkeep")
    public RevisionDtos.RevisionSummary unkeepRevision(
            HttpServletRequest request, @PathVariable("id") String id,
            @PathVariable("revisionId") String revisionId) throws WebloggerException {
        return markKept(request, id, revisionId, false);
    }

    private RevisionDtos.RevisionSummary markKept(HttpServletRequest request, String id, String revisionId,
            boolean kept) throws WebloggerException {
        RevisionedContent<WeblogEntry, WeblogEntryRevision> content = entryContent();
        WeblogEntry entry = requireLiveEntry(request, id);
        requireChangeable(request, entry);
        WeblogEntryRevision revision = content.requireRevision(entry, revisionId);
        applyKeep(() -> content.setKept(revision, kept));
        return content.summary(revision);
    }

    /**
     * Trash, not delete. Goes through the same seam the authoring UI uses --
     * {@link EntryDeletion#trashEntry} -- because the index removal
     * and the {@code weblog.lastModified} bump are not optional now the row
     * survives: a TRASHED entry left in Lucene is findable by site search
     * and links to a permalink that 404s, and {@code WeblogPageCache} has no
     * CacheHandler so {@code lastModified} is the only thing that expires
     * the cached home page (see CLAUDE.md's Trash section). Both of those
     * steps live in {@code WeblogEntryManager.trashWeblogEntry} and {@code
     * EntryDeletion}, never reimplemented here.
     *
     * <p>Trashing an already-trashed entry is refused with 409 rather than
     * silently re-running the trash dance -- {@code trashWeblogEntry} has no
     * such guard of its own (it would just re-save the same TRASHED status),
     * but a caller asking to trash something already trashed almost always
     * means the caller's view of the entry is stale.
     */
    @Operation(operationId = "entriesTrash")
    @ApiResponse(responseCode = "204", description = "Done; no body.")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> trash(HttpServletRequest request,
                                      @PathVariable("id") String id) throws WebloggerException {
        WeblogEntry entry = requireEntry(request, id);
        if (entry.getStatus() == WeblogEntry.PubStatus.TRASHED) {
            throw ApiException.problem(ProblemCode.ENTRY_ALREADY_TRASHED);
        }
        requireChangeable(request, entry);
        EntryDeletion.trashEntry(weblogger, entry);
        weblogger.flush();
        return ResponseEntity.noContent().build();
    }

    /**
     * {@code edits} and {@code expectedContentHash} act on stored text, which a
     * create has none of; {@code revisionNote} labels the revision an update
     * leaves, and a create replaces nothing, so it leaves none.
     */
    private static void refuseUpdateOnlyFields(FieldErrors errors, EntryDtos.EntryWrite body) {
        RevisionedContent.refuseRevisionNote(errors, body.revisionNote());
        if (EntryEdits.sent(body.edits())) {
            errors.add("edits", ProblemCode.EDITS_ON_CREATE);
        }
        RevisionedContent.refuseExpectedHash(errors, body.expectedContentHash());
    }

    /**
     * Previews an existing entry's unsaved text on a scratch entry: the
     * entry itself comes from the usual ownership-checked lookup (refusing a
     * TRASHED entry the same way {@code update} does -- previewing "as
     * though live" a trashed entry is the same side door, just read-only
     * instead of a resurrection), but its text is replaced with whatever the
     * request carries and never saved. Only the server can expand
     * shortcodes -- {@code [gallery]}, {@code [map]} -- so this is the only
     * way an agent can see what it is about to publish before actually
     * publishing it. With {@code edits} in place of {@code text}, it renders
     * what an update with those edits would store. With {@code sourceMarks},
     * each top-level block names its offset in that text.
     */
    @Operation(operationId = "entriesPreview")
    @PostMapping("/{id}/preview")
    public EntryDtos.PreviewView previewExisting(
            HttpServletRequest request, @PathVariable("id") String id,
            @RequestBody EntryDtos.PreviewRequest body) throws WebloggerException {
        WeblogEntry entry = requireLiveEntry(request, id);
        FieldErrors errors = new FieldErrors();
        String text = EntryEdits.resolve(errors, body.text(), body.edits(), entry.getText());
        errors.throwIfAny();
        return renderPreview(entry, text, body.marked());
    }

    /**
     * Previews text for an entry that does not exist yet -- a brand-new,
     * unsaved {@code WeblogEntry} owned by the action weblog, so its
     * shortcodes resolve that weblog's own media and nothing is persisted.
     * {@code edits} need a stored text to apply to, so here they are a 400.
     */
    @Operation(operationId = "entriesPreviewNew")
    @PostMapping("/preview")
    public EntryDtos.PreviewView previewNew(
            HttpServletRequest request,
            @RequestBody EntryDtos.PreviewRequest body) throws WebloggerException {
        if (EntryEdits.sent(body.edits())) {
            throw ApiException.problemOnField("edits", ProblemCode.EDITS_PREVIEW_NEEDS_ID);
        }
        Weblog weblog = requireActionWeblog(request);
        User user = requireAuthenticatedUser(request);
        WeblogEntry entry = new WeblogEntry();
        entry.setWebsite(weblog);
        entry.setCreatorUserName(user.getUserName());
        return renderPreview(entry, body.text(), body.marked());
    }

    /**
     * Sets the scratch entry's text and renders it through the real
     * pipeline -- shortcode expansion, then Markdown, then sanitization --
     * exactly as {@code EntryRenderer.transformedText()} does for a
     * published entry, so a preview cannot disagree with what gets
     * published. A missing or blank {@code text} renders an empty draft
     * rather than failing: previewing a blank editor is a normal moment, not
     * an error. (A missing body never gets here: {@code ApiExceptionHandler}
     * answers it with a 400.)
     *
     * <p>The warnings are {@link PreviewLint}'s, then the SEO body checks'
     * ({@link SeoBodies}, the same ones {@code audit/seo/entries/{id}}
     * reports), each a sentence. Their lookups are reads whose queries never
     * flush ({@code FlushModeType.COMMIT}), so they cannot persist the text
     * set below either.
     *
     * <p>{@code marked}, the editor's preview, renders the shared pipeline
     * with source marks ({@code EntryRenderer.renderMarked}): no entry
     * plugin runs, since the marks are offsets into the text as sent (no
     * plugin is registered in production). The warnings are read from the
     * HTML with the marks taken out, so they are the unmarked preview's.
     */
    private EntryDtos.PreviewView renderPreview(WeblogEntry entry, String text, boolean marked)
            throws WebloggerException {
        // Mutates a JPA-managed entity (when entry came from requireLiveEntry
        // rather than the previewNew scratch path) without saving. Safe only
        // because nothing on this request path calls weblogger.flush() or
        // saveWeblogEntry -- a future change adding either here would
        // silently persist preview text over the stored entry.
        entry.setText(text == null ? "" : text);
        // as the owner's preview: the editor shows it on the main address (PreviewRendering)
        EntryRenderer renderer = weblogger.getEntryRenderer();
        String html = PreviewRendering.render(
                () -> marked ? renderer.renderMarked(entry, entry.getText()) : renderer.transformedText(entry));
        String unmarked = marked ? SourceMarks.strip(html) : html;
        List<String> warnings = new ArrayList<>(PreviewLint.warnings(unmarked));
        warnings.addAll(SeoBodies.warnings(weblogger, entry.getWebsite(), entry, unmarked));
        return new EntryDtos.PreviewView(html, warnings);
    }

    private String permalink(WeblogEntry entry) {
        return weblogger.getUrlStrategy()
                .getWeblogEntryURL(entry.getWebsite(), null, entry.getAnchor(), true);
    }

    /** The entry editor's level; a contributor's limits are applied in the handler (see the class comment). */
    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.WEBLOG_EDIT_DRAFT;
    }

}
