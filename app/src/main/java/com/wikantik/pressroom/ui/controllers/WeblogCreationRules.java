package com.wikantik.pressroom.ui.controllers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.CharSetUtils;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.themes.SharedTheme;
import com.wikantik.pressroom.business.themes.ThemeManager;
import com.wikantik.pressroom.config.ProtectedPaths;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.controllers.core.CreateWeblogBean;
import com.wikantik.pressroom.ui.controllers.util.LocaleAndTimeZoneChoices;

/**
 * Who may create a weblog, and what a new weblog's handle, name, theme,
 * locale and zone must be: one home for the Create Weblog page and
 * {@code POST /api/v1/weblogs}. Creation only: this class does not touch an existing weblog, but
 * one that already holds a handle since reserved is no longer served at {@code /<handle>} on the
 * site host (the request mapper skips every reserved first segment, see
 * {@code WeblogRequestMapperProtectedUrlsTest}); on its own custom domain it is unaffected.
 */
public final class WeblogCreationRules {

    /** handle, name and tagline are varchar(255). */
    public static final int MAX_TEXT = 255;

    /** A handle's longest length: it is the {@code objectid} (varchar(48)) of the owner's permission row. */
    public static final int MAX_HANDLE = 48;
    /** The $site-wide aggregator theme; it breaks any weblog that adopts it. */
    private static final String SITEWIDE_ONLY_THEME_ID = "frontpage";

    /** The theme a fresh create form preselects, when it is enabled. */
    public static final String DEFAULT_THEME_ID = "journal";

    /**
     * The enabled shared themes a new weblog may start on, in the theme manager's order: every theme but
     * {@code frontpage}, which a brand-new weblog can never be grandfathered on, so it is left out
     * unconditionally. The one list the create form's picker, the create route's check and
     * {@code GET /v1/meta/weblog-options} all use.
     */
    public static List<SharedTheme> offeredThemes(ThemeManager themes) {
        return themes.getEnabledThemesList().stream()
                .filter(t -> !SITEWIDE_ONLY_THEME_ID.equals(t.getId()))
                .toList();
    }

    /**
     * One refusal; status is the API's (400, 403 or 409); field is the form
     * field id, null for the page. {@code messageKey} is the form's text;
     * {@code detail} is the API's English, and {@code reason} with {@code
     * args} what the API keys it by (spec 2026-11-20-api-contract-design): each reason is one meaning, its args the values its text
     * names, as they read in {@code detail}.
     */
    public record Violation(String field, String messageKey, String detail, int status, Reason reason,
                            List<String> args) {
        public Violation {
            args = List.copyOf(args);
        }
    }

    /** What a {@link Violation} means, for the API's problem code. */
    public enum Reason {
        CREATION_DISABLED, ONE_BLOG_LIMIT, REQUIRED, TOO_LONG, THEME_NOT_OFFERED, LOCALE_INVALID,
        TIME_ZONE_INVALID, HANDLE_INVALID, HANDLE_RESERVED, HANDLE_IN_USE, HANDLE_HELD_BY_SITE_PAGE,
        EMAIL_INVALID
    }

    /** The site's settings and managers the rules consult. */
    public record Context(boolean creationAllowed, boolean groupBlogging, String allowedChars,
                          Set<String> reservedPaths, List<String> themeIds,
                          UserManager users, WeblogManager weblogs,
                          WeblogPageManager pages) {
        public Context {
            reservedPaths = Set.copyOf(reservedPaths);
            themeIds = List.copyOf(themeIds);
        }

        public static Context current(Weblogger weblogger) {
            String allowed = WebloggerConfig.getProperty("username.allowedChars");
            Set<String> reserved = ProtectedPaths.site();
            List<String> themes = offeredThemes(weblogger.getThemeManager()).stream()
                    .map(SharedTheme::getId)
                    .toList();
            return new Context(
                    WebloggerRuntimeConfig.getBooleanProperty("site.allowUserWeblogCreation"),
                    WebloggerRuntimeConfig.getBooleanProperty("groupblogging.enabled"),
                    StringUtils.isBlank(allowed) ? AccountRules.DEFAULT_ALLOWED_CHARS : allowed,
                    reserved, themes, weblogger.getUserManager(), weblogger.getWeblogManager(),
                    weblogger.getWeblogPageManager());
        }
    }

    private WeblogCreationRules() {
    }

    /** Null when this user may create a weblog, else the 403 refusal. A lookup that fails throws. */
    public static Violation mayCreate(User user, Context context) throws WebloggerException {
        if (!context.creationAllowed()) {
            return new Violation(null, "createWebsite.disabled", "Weblog creation is turned off on this site.", 403,
                    Reason.CREATION_DISABLED, List.of());
        }
        if (!context.groupBlogging() && !context.users().getWeblogPermissions(user).isEmpty()) {
            return new Violation(null, "createWebsite.oneBlogLimit", "This site allows one weblog per user.", 403,
                    Reason.ONE_BLOG_LIMIT, List.of());
        }
        return null;
    }

    /** Every broken field rule, handle first. A lookup that fails throws. */
    public static List<Violation> check(CreateWeblogBean bean, Context context) throws WebloggerException {
        List<Violation> found = new ArrayList<>();
        checkHandle(bean.getHandle(), context, found);
        if (StringUtils.isBlank(bean.getName())) {
            found.add(new Violation("name", "createWeblog.error.nameRequired", "name is required.", 400,
                    Reason.REQUIRED, List.of("name")));
        } else if (bean.getName().trim().length() > MAX_TEXT) {
            found.add(tooLong("name", "name"));
        }
        if (bean.getDescription() != null && bean.getDescription().length() > MAX_TEXT) {
            found.add(tooLong("description", "tagline"));
        }
        if (StringUtils.trimToNull(bean.getCopyright()) != null
                && bean.getCopyright().trim().length() > MAX_TEXT) {
            found.add(tooLong("copyright", "copyright"));
        }
        if (bean.getTheme() == null || !context.themeIds().contains(bean.getTheme())) {
            String themes = String.join(", ", context.themeIds());
            found.add(new Violation("theme", "createWeblog.error.invalidTheme",
                    "theme must be one of: " + themes + ".", 400, Reason.THEME_NOT_OFFERED, List.of(themes)));
        }
        String locale = StringUtils.trimToNull(bean.getLocale());
        if (locale != null && !LocaleAndTimeZoneChoices.offersLocale(locale)) {
            found.add(new Violation("locale", "websiteSettings.locale.invalid",
                    "locale must be one the settings form offers, for example en_US.", 400,
                    Reason.LOCALE_INVALID, List.of()));
        }
        String zone = StringUtils.trimToNull(bean.getTimeZone());
        if (zone != null && !LocaleAndTimeZoneChoices.offersTimeZone(zone)) {
            found.add(new Violation("timeZone", "websiteSettings.timeZone.invalid",
                    "timeZone must be a time zone id, for example Europe/Berlin.", 400,
                    Reason.TIME_ZONE_INVALID, List.of()));
        }
        return found;
    }

    /**
     * The refusal of the address a creator gives for the weblog, or null: held to the settings screen's rule
     * ({@link BusinessRules#isEmail}), or a typo is stored and readers' messages go nowhere. Blank gives none, and the
     * person's own address, which stands in for it, is not judged: they could not create a weblog at all. An agent's
     * own is no mailbox.
     */
    public static Violation emailProblem(String given, User user) {
        String email = StringUtils.trimToNull(given);
        boolean own = !user.isAgent() && email != null && email.equals(user.getEmailAddress());
        if (email == null || own || BusinessRules.isEmail(email)) {
            return null;
        }
        return new Violation("emailAddress", "personForm.error.email",
                "emailAddress must be an email address, for example owner@example.com.", 400,
                Reason.EMAIL_INVALID, List.of());
    }

    /** A text field over {@link #MAX_TEXT}; {@code label} is the name its message gives it. */
    private static Violation tooLong(String field, String label) {
        return new Violation(field, "createWeblog.error.tooLong",
                "'" + label + "' must be " + MAX_TEXT + " characters or fewer.", 400,
                Reason.TOO_LONG, List.of(label, Integer.toString(MAX_TEXT)));
    }

    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Lower-cases a handle only after the check above has confined it to "
                    + "username.allowedChars (A-Za-z0-9 unless the operator widens it), to compare it with "
                    + "the reserved paths.")
    private static void checkHandle(String handle, Context context, List<Violation> found)
            throws WebloggerException {
        if (StringUtils.isBlank(handle)) {
            found.add(new Violation("handle", "createWeblog.error.invalidHandle", "handle is required.", 400,
                    Reason.REQUIRED, List.of("handle")));
        } else if (!CharSetUtils.keep(handle, context.allowedChars()).equals(handle)
                || handle.length() > MAX_HANDLE) {
            found.add(new Violation("handle", "createWeblog.error.invalidHandle",
                    "handle may use only " + context.allowedChars() + ", at most " + MAX_HANDLE + " characters.",
                    400, Reason.HANDLE_INVALID,
                    List.of(String.valueOf(context.allowedChars()), Integer.toString(MAX_HANDLE))));
        } else if (context.reservedPaths().contains(handle.toLowerCase(Locale.ROOT))) {
            found.add(new Violation("handle", "createWeblog.error.reservedHandle",
                    "handle \"" + handle + "\" is reserved for the site's own pages.", 400,
                    Reason.HANDLE_RESERVED, List.of(handle)));
        } else if (context.weblogs().getWeblogByHandle(handle, null) != null) {
            // null, not the one-argument lookup: that answers only for visible
            // weblogs, and a disabled one still holds its handle (ws_handle_uq).
            found.add(new Violation("handle", "createWeblog.error.handleExists",
                    "A weblog with that handle already exists.", 409, Reason.HANDLE_IN_USE, List.of()));
        } else if (holdsSitePage(handle, context)) {
            // A site page is served at /<slug>; a draft holds its slug too,
            // or publishing it later would collide with a blog made meanwhile.
            found.add(new Violation("handle", "createWeblog.error.handleIsSitePage",
                    "A page of the site already uses that address.", 409, Reason.HANDLE_HELD_BY_SITE_PAGE,
                    List.of()));
        }
    }

    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Lower-cases a slug or handle only to compare it with handles and protected paths, "
                    + "which are ASCII; a mismatch can only miss a clash, never let one name stand for "
                    + "another, and the database unique index on the handle remains the backstop.")
    private static boolean holdsSitePage(String handle, Context context) throws WebloggerException {
        Weblog site = context.weblogs().getSiteSpace();
        if (site == null) {
            return false;
        }
        // The trash too: a trashed site page keeps its address until it is
        // restored or deleted for good.
        List<WeblogPage> held = new ArrayList<>(context.pages().getPages(site));
        held.addAll(context.pages().getTrashedPages(site));
        for (WeblogPage page : held) {
            if (page.getSlug() != null
                    && page.getSlug().toLowerCase(Locale.ROOT).equals(handle.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** Creates the weblog exactly as the page always has: addWeblog with the user as creator. */
    public static Weblog create(CreateWeblogBean bean, User user, WeblogManager weblogs)
            throws WebloggerException {
        Weblog weblog = new Weblog(bean.getHandle(), user.getUserName(), bean.getName().trim(),
                bean.getDescription(), StringUtils.trim(bean.getEmailAddress()), bean.getTheme(),
                bean.getLocale(), bean.getTimeZone());
        weblog.setCopyright(StringUtils.trimToNull(bean.getCopyright()));
        weblogs.addWeblog(weblog);
        return weblog;
    }
}
