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
package com.wikantik.pressroom.ui.controllers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.discovery.DiscoveryEligibility;
import com.wikantik.pressroom.business.newsletter.EntryMailer;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.EntryOrder;
import com.wikantik.pressroom.pojos.PageWidth;
import com.wikantik.pressroom.pojos.SiteSettings;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.controllers.editor.WeblogConfigBean;
import com.wikantik.pressroom.ui.controllers.util.LocaleAndTimeZoneChoices;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The rules a weblog's settings must satisfy: one home for the settings form
 * and {@code PATCH /api/v1/weblogs/{handle}},
 * so the two cannot drift. Each rule judges the settings as they will be
 * after the change. A {@link Violation} names every field its rule involves:
 * the form marks the first, and the API reports a violation only when its
 * request touched one of them, so a value stored before a rule existed
 * cannot block an unrelated change.
 */
public final class WeblogSettingsRules {

    private static final Logger log = LoggerFactory.getLogger(WeblogSettingsRules.class);

    /** icon, about and booking_url are varchar(255). */
    public static final int MAX_TEXT = 255;
    /** place_locality and place_region are varchar(128). */
    public static final int MAX_PLACE_TEXT = 128;
    /** The most blogs one blog may name as related. */
    public static final int MAX_RELATED_BLOGS = 10;

    /** The longest refused handle echoed back in a problem: the reply stays small whatever was typed. */
    static final int MAX_ECHOED_HANDLE = 100;

    private static final Pattern UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern COUNTRY = Pattern.compile("^[A-Za-z]{2}$");
    private static final BigDecimal MAX_LAT = new BigDecimal(90);
    private static final BigDecimal MAX_LNG = new BigDecimal(180);
    private static final String LODGING_BUSINESS = "LodgingBusiness";

    /**
     * One broken rule. {@code fields} are bean property names, the first the
     * one the form marks; {@code labelKey} and {@code max} are set only for a
     * too-long value, whose message takes the field's label and the limit.
     * {@code detail} is the API's English, and {@code reason} with {@code
     * args} what the API keys it by (spec 2026-11-20-api-contract-design): each reason is one meaning, its args the values its text
     * names, as they read in {@code detail}.
     */
    public record Violation(List<String> fields, String messageKey, String labelKey, Integer max,
                            String detail, boolean conflict, Reason reason, List<String> args) {
        public Violation {
            fields = List.copyOf(fields);
            args = List.copyOf(args);
        }

        public String field() {
            return fields.get(0);
        }

        public boolean involvesAny(Set<String> names) {
            return fields.stream().anyMatch(names::contains);
        }
    }

    /** What a {@link Violation} means, for the API's problem code. */
    public enum Reason {
        ENTRY_DISPLAY_COUNT, LOCALE_INVALID, TIME_ZONE_INVALID, EMAIL_INVALID, ENTRY_ORDER, PAGE_WIDTH, SITE_PALETTE, SITE_TYPE_PAIR, SITE_HEADER, SITE_DENSITY,
        SITE_IMAGES, SITE_LOGO, FAVICON, TOO_LONG, NOT_UUID,
        BUSINESS_UNKNOWN, FRONT_PAGE, PRIVACY_PAGE, PLACE_TYPE, PLACE_LOCALITY_REQUIRED, PLACE_COUNTRY, PLACE_LAT,
        PLACE_LNG, BOOKING_URL, CUSTOM_DOMAIN_MALFORMED, CUSTOM_DOMAIN_SITE_HOST, CUSTOM_DOMAIN_TAKEN,
        CUSTOM_DOMAIN_UNCHECKABLE, RELATED_BLOGS, RELATED_BLOGS_TOO_MANY, RELATED_BLOGS_SELF,
        NEWSLETTER_AUTO_NO_LIST, NEWSLETTER_AUTO_NOT_CONFIGURED, NEWSLETTER_AUTO_NO_ADDRESS
    }

    /** What the rules need beyond the bean: the weblog itself, the site, three lookups and the media store's weblogger. */
    public record Context(Weblog weblog, int maxEntries, String siteAbsoluteUrl,
                          BusinessManager businesses, WeblogManager weblogs, WeblogPageManager pages,
                          Weblogger weblogger) {
        public static Context current(Weblog weblog, Weblogger weblogger) {
            return new Context(weblog,
                    WebloggerRuntimeConfig.getIntProperty("site.pages.maxEntries"),
                    WebloggerRuntimeConfig.getPropertyWithConfigFallback("site.absoluteurl"),
                    weblogger.getBusinessManager(), weblogger.getWeblogManager(),
                    weblogger.getWeblogPageManager(), weblogger);
        }

        public String ownHandle() {
            return weblog.getHandle();
        }
    }

    private WeblogSettingsRules() {
    }

    public static List<Violation> check(WeblogConfigBean bean, Context context) {
        List<Violation> found = new ArrayList<>();
        int count = bean.getEntryDisplayCount();
        if (count < 1 || (context.maxEntries() > 0 && count > context.maxEntries())) {
            found.add(simple("entryDisplayCount", "websiteSettings.error.entryDisplayCount",
                    "entryDisplayCount must be between 1 and " + context.maxEntries() + ".",
                    Reason.ENTRY_DISPLAY_COUNT, Integer.toString(context.maxEntries())));
        }
        // Blank is refused too: stored blank, a locale reads as the server's default
        // and a time zone as GMT, so the blog would change silently.
        String locale = StringUtils.trimToNull(bean.getLocale());
        if (!LocaleAndTimeZoneChoices.offersLocale(locale)) {
            found.add(simple("locale", "websiteSettings.locale.invalid",
                    "locale must be one the settings form offers, for example en_US.", Reason.LOCALE_INVALID));
        }
        String zone = StringUtils.trimToNull(bean.getTimeZone());
        if (!LocaleAndTimeZoneChoices.offersTimeZone(zone)) {
            found.add(simple("timeZone", "websiteSettings.timeZone.invalid",
                    "timeZone must be a time zone id, for example Europe/Berlin.", Reason.TIME_ZONE_INVALID));
        }
        String email = StringUtils.trimToNull(bean.getEmailAddress());
        if (email != null && (email.length() > MAX_TEXT || !BusinessRules.isEmail(email))) {
            found.add(simple("emailAddress", "personForm.error.email",
                    "emailAddress must be an email address, for example owner@example.com.", Reason.EMAIL_INVALID));
        }
        if (EntryOrder.parse(bean.getEntryOrder()).isEmpty()) {
            found.add(simple("entryOrder", "weblogSettings.error.entryOrder",
                    "entryOrder must be NEWEST or OLDEST.", Reason.ENTRY_ORDER));
        }
        if (PageWidth.parse(bean.getPageWidth()).isEmpty()) {
            found.add(simple("pageWidth", "weblogSettings.error.pageWidth",
                    "pageWidth must be STANDARD or WIDE.", Reason.PAGE_WIDTH));
        }
        checkSiteLook(bean, context, found);
        tooLong("copyright", "websiteSettings.copyright", bean.getCopyright(), MAX_TEXT, found);
        tooLong("icon", "websiteSettings.icon", bean.getIcon(), MAX_TEXT, found);
        tooLong("about", "websiteSettings.about", bean.getAbout(), MAX_TEXT, found);
        mustBeUuid("newsletterListUuid", "websiteSettings.newsletterListUuid.invalid", bean.getNewsletterListUuid(), found);
        checkNewsletterAuto(bean, context, found);
        checkBusiness(bean, context, found);
        checkFrontDoor(bean, context, found);
        checkPrivacyPage(bean, context, found);
        checkPlace(bean, found);
        checkCustomDomain(bean, context, found);
        checkRelatedBlogs(bean, context, found);
        return found;
    }

    /**
     * Emailing new posts needs a list for as long as it is on. The site's side (listmonk's API, and the postal
     * address the law asks of such mail) is asked for only when it is turned on: a site that loses either must
     * not keep the blog from saving its other settings.
     */
    private static void checkNewsletterAuto(WeblogConfigBean bean, Context context, List<Violation> found) {
        if (!bean.isNewsletterAuto()) {
            return;
        }
        if (StringUtils.isBlank(bean.getNewsletterListUuid())) {
            found.add(new Violation(List.of("newsletterListUuid", "newsletterAuto"),
                    "websiteSettings.newsletterAuto.noList", null, null, "newsletterAuto needs a newsletter list.",
                    false, Reason.NEWSLETTER_AUTO_NO_LIST, List.of()));
        }
        if (context.weblog().isNewsletterAuto()) {
            return;
        }
        if (!context.weblogger().getEntryMailer().isConfigured()) {
            found.add(simple("newsletterAuto", "websiteSettings.newsletterAuto.notConfigured",
                    "newsletterAuto needs the site's Listmonk API credentials.",
                    Reason.NEWSLETTER_AUTO_NOT_CONFIGURED));
        }
        if (StringUtils.isBlank(WebloggerRuntimeConfig.getProperty(EntryMailer.POSTAL_ADDRESS))) {
            found.add(simple("newsletterAuto", "websiteSettings.newsletterAuto.noAddress",
                    "newsletterAuto needs the site setting newsletter.postalAddress.",
                    Reason.NEWSLETTER_AUTO_NO_ADDRESS));
        }
    }

    /**
     * Whether {@code weblog} may newly name {@code other} as related: another
     * blog that {@code DiscoveryEligibility} accepts. The save's check below and
     * the list the settings form offers
     * ({@code GET /v1/weblogs/{handle}/related-blogs/candidates}) both ask this,
     * so the form never offers a blog the save would refuse.
     */
    public static boolean mayNameAsRelated(Weblog weblog, Weblog other) {
        return other != null && !other.getId().equals(weblog.getId()) && DiscoveryEligibility.isEligible(other);
    }

    /**
     * The related blogs: at most {@link #MAX_RELATED_BLOGS}, never the blog
     * itself, each a blog {@code DiscoveryEligibility} accepts. The site space,
     * an unknown handle and a hidden or unlisted blog read the same, so the
     * setting reveals nothing; a blog the weblog already lists passes even if it
     * became ineligible since, so settings sent back as read still save. Case is
     * ignored and a repeat counts once; the bean is left holding the blogs' own
     * handles, in handle order, which is what the save stores. A lookup that
     * could not run refuses, as an unknown blog. It stops at the first refusal,
     * so a long list costs at most eleven lookups.
     */
    private static void checkRelatedBlogs(WeblogConfigBean bean, Context context, List<Violation> found) {
        List<String> asked = bean.getRelatedBlogs();
        if (asked == null) {
            return;
        }
        Map<String, String> chosen = new LinkedHashMap<>();
        AllWeblogs all = new AllWeblogs(context.weblogs());
        for (String raw : asked) {
            String handle = StringUtils.trimToNull(raw);
            if (handle == null) {
                continue;
            }
            Weblog related = relatedBlog(handle, context, all);
            if (related != null && related.getId().equals(context.weblog().getId())) {
                found.add(simple("relatedBlogs", "weblogSettings.error.relatedBlogsSelf",
                        "A blog cannot name itself as related.", Reason.RELATED_BLOGS_SELF));
                return;
            }
            if (!mayNameAsRelated(context.weblog(), related)
                    && (related == null || !context.weblog().getRelatedWeblogIds().contains(related.getId()))) {
                // Echoed back, so bounded: whatever was typed, the reply stays small.
                String shown = StringUtils.abbreviate(handle, MAX_ECHOED_HANDLE);
                found.add(simple("relatedBlogs", "weblogSettings.error.relatedBlogs",
                        shown + " is not a blog of this site that can be named as related.",
                        Reason.RELATED_BLOGS, shown));
                return;
            }
            chosen.put(related.getId(), related.getHandle());
            if (chosen.size() > MAX_RELATED_BLOGS) {
                found.add(simple("relatedBlogs", "weblogSettings.error.relatedBlogsTooMany",
                        "relatedBlogs may name at most " + MAX_RELATED_BLOGS + " blogs.",
                        Reason.RELATED_BLOGS_TOO_MANY, Integer.toString(MAX_RELATED_BLOGS)));
                return;
            }
        }
        bean.setRelatedBlogs(chosen.values().stream().sorted().toList());
    }

    /**
     * The blog {@code handle} names: the one with exactly that handle, else the
     * only one whose handle matches it ignoring case (against {@code all}, read
     * once per check); null when none does, or when the lookup could not run.
     */
    @SuppressFBWarnings(value = "IMPROPER_UNICODE", justification = "Finds a blog by a handle typed in another "
            + "case, after the exact lookup failed; it decides only which blog was meant, and the blog found is "
            + "then judged by id and eligibility like any other.")
    private static Weblog relatedBlog(String handle, Context context, AllWeblogs all) {
        if (!Weblog.hasHandleCharacters(handle) && !Weblog.SITE_SPACE_HANDLE.equals(handle)) {
            return null;
        }
        try {
            Weblog exact = context.weblogs().getWeblogByHandle(handle, null);
            if (exact != null) {
                return exact;
            }
            List<Weblog> ignoringCase = all.get().stream()
                    .filter(w -> handle.equalsIgnoreCase(w.getHandle())).toList();
            return ignoringCase.size() == 1 ? ignoringCase.get(0) : null;
        } catch (WebloggerException e) {
            // A lookup that could not run is not one that passed.
            log.error("Error checking related blog {}", handle, e);
            return null;
        }
    }

    /** Every weblog, read on first use and at most once per check, however many handles miss the exact lookup. */
    private static final class AllWeblogs {
        private final WeblogManager weblogs;
        private List<Weblog> read;

        AllWeblogs(WeblogManager weblogs) {
            this.weblogs = weblogs;
        }

        List<Weblog> get() throws WebloggerException {
            if (read == null) {
                read = weblogs.getWeblogs(null, null, null, null, 0, -1);
            }
            return read;
        }
    }

    private static void checkSiteLook(WeblogConfigBean bean, Context context, List<Violation> found) {
        if (SiteSettings.Palette.parse(bean.getSitePalette()).isEmpty()) {
            found.add(simple("sitePalette", "weblogSettings.error.sitePalette",
                    "sitePalette must be one of the site palettes.", Reason.SITE_PALETTE));
        }
        if (SiteSettings.TypePair.parse(bean.getSiteTypePair()).isEmpty()) {
            found.add(simple("siteTypePair", "weblogSettings.error.siteTypePair",
                    "siteTypePair must be one of the site type pairs.", Reason.SITE_TYPE_PAIR));
        }
        if (SiteSettings.HeaderStyle.parse(bean.getSiteHeader()).isEmpty()) {
            found.add(simple("siteHeader", "weblogSettings.error.siteHeader",
                    "siteHeader must be INLINE, CENTRED or MINIMAL.", Reason.SITE_HEADER));
        }
        if (SiteSettings.Density.parse(bean.getSiteDensity()).isEmpty()) {
            found.add(simple("siteDensity", "weblogSettings.error.siteDensity",
                    "siteDensity must be COMFORTABLE or COMPACT.", Reason.SITE_DENSITY));
        }
        if (SiteSettings.ImageStyle.parse(bean.getSiteImages()).isEmpty()) {
            found.add(simple("siteImages", "weblogSettings.error.siteImages",
                    "siteImages must be ROUNDED or SQUARE.", Reason.SITE_IMAGES));
        }
        checkSiteLogo(bean, context, found);
        checkFavicon(bean, context, found);
    }

    /**
     * The logo must be a public image of this very blog (the rule an entry's
     * featured image follows). A foreign, private, deleted or non-image id
     * reads the same. An id equal to the stored one is not re-judged, so a
     * settings form sent back as read never fails on a file deleted since.
     */
    private static void checkSiteLogo(WeblogConfigBean bean, Context context, List<Violation> found) {
        String id = StringUtils.trimToNull(bean.getSiteLogo());
        if (id == null || id.equals(context.weblog().getSiteLogoId())) {
            return;
        }
        if (WeblogOwnership.publicImage(context.weblogger(), id, context.weblog()) == null) {
            found.add(simple("siteLogo", "weblogSettings.error.siteLogo",
                    "siteLogo must be the id of a public image of this blog.", Reason.SITE_LOGO));
        }
    }

    /**
     * The favicon follows the logo rule: a public image of this very blog, one
     * message for a foreign, private, deleted or non-image id, and a stored id
     * resubmitted unchanged is not re-judged.
     */
    private static void checkFavicon(WeblogConfigBean bean, Context context, List<Violation> found) {
        String id = StringUtils.trimToNull(bean.getFavicon());
        if (id == null || id.equals(context.weblog().getFaviconId())) {
            return;
        }
        if (WeblogOwnership.publicImage(context.weblogger(), id, context.weblog()) == null) {
            found.add(simple("favicon", "weblogSettings.error.favicon",
                    "favicon must be the id of a public image of this blog.", Reason.FAVICON));
        }
    }

    private static void checkBusiness(WeblogConfigBean bean, Context context, List<Violation> found) {
        String businessId = StringUtils.trimToNull(bean.getBusinessId());
        if (businessId == null) {
            return;
        }
        boolean known;
        try {
            known = context.businesses().getBusiness(businessId) != null;
        } catch (WebloggerException e) {
            // A lookup that could not run is not one that passed.
            log.error("Error checking business", e);
            known = false;
        }
        if (!known) {
            found.add(simple("businessId", "websiteSettings.business.invalid", "No such business.",
                    Reason.BUSINESS_UNKNOWN));
        }
    }

    /**
     * The front page must be a published page of this very blog. Another
     * blog's page and an unknown id read the same: the API never reveals what
     * the caller may not see. The site space has no front-door setting.
     */
    private static void checkFrontDoor(WeblogConfigBean bean, Context context, List<Violation> found) {
        String pageId = StringUtils.trimToNull(bean.getFrontPageId());
        if (pageId == null) {
            return;
        }
        boolean usable = false;
        if (!context.weblog().isSiteSpace()) {
            try {
                WeblogPage page = context.pages().getPage(pageId);
                usable = page != null && page.getStatus() == WeblogPage.PubStatus.PUBLISHED
                        && page.getWeblog() != null
                        && Objects.equals(page.getWeblog().getId(), context.weblog().getId());
            } catch (WebloggerException e) {
                // A lookup that could not run is not one that passed.
                log.error("Error checking front page", e);
            }
        }
        if (!usable) {
            found.add(simple("frontPageId", "weblogSettings.error.frontDoor",
                    "frontPage must be the id of a published page of this blog.", Reason.FRONT_PAGE));
        }
    }

    /**
     * The privacy page must be a published page of this very blog (its front
     * page included). Another blog's page, a site page (which belongs to the
     * site space), a draft, a trashed page and an unknown id read the same:
     * the API never reveals what the caller may not see. The site space has
     * no setting of its own: its footer follows {@code site.privacy.page}.
     * Checked at the write only: a page that later stops being published
     * keeps the setting, and the footer falls back while it is away.
     */
    private static void checkPrivacyPage(WeblogConfigBean bean, Context context, List<Violation> found) {
        String pageId = StringUtils.trimToNull(bean.getPrivacyPageId());
        if (pageId == null) {
            return;
        }
        boolean usable = false;
        if (!context.weblog().isSiteSpace()) {
            try {
                WeblogPage page = context.pages().getPage(pageId);
                usable = page != null && page.getStatus() == WeblogPage.PubStatus.PUBLISHED
                        && page.getWeblog() != null
                        && Objects.equals(page.getWeblog().getId(), context.weblog().getId());
            } catch (WebloggerException e) {
                // A lookup that could not run is not one that passed.
                log.error("Error checking privacy page", e);
            }
        }
        if (!usable) {
            found.add(simple("privacyPageId", "weblogSettings.error.privacyPage",
                    "privacyPage must be the id of a published page of this blog.", Reason.PRIVACY_PAGE));
        }
    }

    private static void checkPlace(WeblogConfigBean bean, List<Violation> found) {
        String placeType = StringUtils.trimToNull(bean.getPlaceType());
        if (placeType != null && !LODGING_BUSINESS.equals(placeType)) {
            found.add(simple("placeType", "websiteSettings.placeType.invalid",
                    "placeType must be LodgingBusiness.", Reason.PLACE_TYPE));
        } else if (placeType != null && StringUtils.isBlank(bean.getPlaceLocality())) {
            found.add(new Violation(List.of("placeLocality", "placeType"), "websiteSettings.placeLocality.required",
                    null, null, "A place needs a placeLocality (a town or city).", false,
                    Reason.PLACE_LOCALITY_REQUIRED, List.of()));
        }
        String country = StringUtils.trimToNull(bean.getPlaceCountry());
        if (country != null && !COUNTRY.matcher(country).matches()) {
            found.add(simple("placeCountry", "websiteSettings.placeCountry.invalid",
                    "placeCountry must be a two-letter country code.", Reason.PLACE_COUNTRY));
        }
        String lat = StringUtils.trimToNull(bean.getPlaceLat());
        String lng = StringUtils.trimToNull(bean.getPlaceLng());
        if (!withinRange(lat, MAX_LAT) || (lat == null && lng != null)) {
            found.add(new Violation(List.of("placeLat", "placeLng"), "websiteSettings.placeLat.invalid", null, null,
                    "placeLat must be between -90 and 90, given together with placeLng.", false,
                    Reason.PLACE_LAT, List.of()));
        }
        if (!withinRange(lng, MAX_LNG) || (lng == null && lat != null)) {
            found.add(new Violation(List.of("placeLng", "placeLat"), "websiteSettings.placeLng.invalid", null, null,
                    "placeLng must be between -180 and 180, given together with placeLat.", false,
                    Reason.PLACE_LNG, List.of()));
        }
        tooLong("placeLocality", "websiteSettings.placeLocality", bean.getPlaceLocality(), MAX_PLACE_TEXT, found);
        tooLong("placeRegion", "websiteSettings.placeRegion", bean.getPlaceRegion(), MAX_PLACE_TEXT, found);
        String bookingUrl = StringUtils.trimToNull(bean.getBookingUrl());
        if (bookingUrl != null && !BusinessRules.isHttpUrl(bookingUrl)) {
            found.add(simple("bookingUrl", "websiteSettings.bookingUrl.invalid",
                    "bookingUrl must be an http or https URL.", Reason.BOOKING_URL));
        } else {
            tooLong("bookingUrl", "websiteSettings.bookingUrl", bookingUrl, MAX_TEXT, found);
        }
    }

    private static void checkCustomDomain(WeblogConfigBean bean, Context context, List<Violation> found) {
        String customDomain = CustomDomainRules.normalise(bean.getCustomDomain());
        bean.setCustomDomain(customDomain);
        if (customDomain == null) {
            return;
        }
        if (!CustomDomainRules.isWellFormed(customDomain)) {
            found.add(simple("customDomain", "websiteSettings.customDomain.invalid",
                    "customDomain must be a well-formed hostname.", Reason.CUSTOM_DOMAIN_MALFORMED));
        } else if (CustomDomainRules.isSiteHost(customDomain, context.siteAbsoluteUrl())) {
            // Resolving the site's own host to one weblog loops every request (see WeblogsApi's history).
            found.add(simple("customDomain", "websiteSettings.customDomain.isSiteHost",
                    "customDomain must not be the site's own hostname.", Reason.CUSTOM_DOMAIN_SITE_HOST));
        } else {
            try {
                Weblog claimant = context.weblogs().getWeblogByCustomDomain(customDomain);
                if (claimant != null && !claimant.getHandle().equals(context.ownHandle())) {
                    found.add(new Violation(List.of("customDomain"), "websiteSettings.customDomain.taken",
                            null, null, "customDomain is already in use by another weblog.", true,
                            Reason.CUSTOM_DOMAIN_TAKEN, List.of()));
                }
            } catch (WebloggerException e) {
                log.error("Error checking custom domain", e);
                found.add(simple("customDomain", "websiteSettings.customDomain.invalid",
                        "customDomain could not be checked; try again.", Reason.CUSTOM_DOMAIN_UNCHECKABLE));
            }
        }
    }

    private static void mustBeUuid(String field, String messageKey, String raw, List<Violation> found) {
        String value = StringUtils.trimToNull(raw);
        if (value != null && !UUID.matcher(value).matches()) {
            found.add(simple(field, messageKey, field + " must be a UUID.", Reason.NOT_UUID, field));
        }
    }

    private static void tooLong(String field, String labelKey, String raw, int max, List<Violation> found) {
        String value = StringUtils.trimToNull(raw);
        if (value != null && value.length() > max) {
            found.add(new Violation(List.of(field), "businesses.error.tooLong", labelKey, max,
                    "'" + field + "' must be " + max + " characters or fewer.", false,
                    Reason.TOO_LONG, List.of(field, Integer.toString(max))));
        }
    }

    /** True when blank, or a plain decimal whose magnitude is at most {@code limit}. */
    private static boolean withinRange(String text, BigDecimal limit) {
        if (text == null) {
            return true;
        }
        BigDecimal value = WeblogConfigBean.toDecimal(text);
        return value != null && value.abs().compareTo(limit) <= 0;
    }

    private static Violation simple(String field, String messageKey, String detail, Reason reason, String... args) {
        return new Violation(List.of(field), messageKey, null, null, detail, false, reason, List.of(args));
    }
}
