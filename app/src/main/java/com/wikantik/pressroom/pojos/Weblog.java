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

package com.wikantik.pressroom.pojos;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import org.apache.commons.lang3.builder.EqualsBuilder;
import org.apache.commons.lang3.builder.HashCodeBuilder;
import com.wikantik.pressroom.util.I18nUtils;
import com.wikantik.pressroom.util.Utilities;


/**
 * One blog: its settings, and the owner of its entries, pages, categories, media
 * folders and templates. Users are tied to it by their weblog permissions. Create,
 * fetch and save weblogs through {@code WeblogManager}.
 *
 * @author David M Johnson
 */
public class Weblog implements Serializable {
    
    public static final long serialVersionUID = 206437645033737127L;

    /** The handle of the site space; the hyphen keeps a user from ever creating it. */
    public static final String SITE_SPACE_HANDLE = "site-space";
    

    
    // Simple properties
    private String  id               = EntityIds.newId();
    private String  handle;
    private String  name;
    private String  tagline;
    private String  copyright;
    private boolean siteSpace;
    private String  emailAddress;
    private String  editorTheme;
    private String  locale;
    private String  timeZone;
    private Boolean visible          = Boolean.TRUE;
    private Boolean active           = Boolean.TRUE;
    private Boolean commentsEnabled  = Boolean.FALSE;
    private Boolean commentNotify    = Boolean.TRUE;
    private Boolean showMoreFromSite = Boolean.TRUE;
    private Boolean shareRowEnabled  = Boolean.TRUE;
    private String  entryOrder       = EntryOrder.NEWEST.name();
    private String  pageWidth        = PageWidth.WIDE.name();
    private String  sitePalette     = SiteSettings.Palette.CHALK.name();
    private String  siteTypePair    = SiteSettings.TypePair.SYSTEM.name();
    private String  siteHeader      = SiteSettings.HeaderStyle.INLINE.name();
    private String  siteDensity     = SiteSettings.Density.COMFORTABLE.name();
    private String  siteImages      = SiteSettings.ImageStyle.ROUNDED.name();
    private String  siteLogoId;
    private String  faviconId;
    private String  frontPageId;
    private String  privacyPageId;
    private Date    dateCreated      = new Date();
    private int     entryDisplayCount = 15;
    private Date    lastModified     = new Date();
    private String  iconPath;
    private String  about;
    private String  creator;
    private String  newsletterListUuid;
    private Timestamp newsletterAutoSince;
    private String  customDomain;
    private Business business;
    private String  placeType;
    private String  placeLocality;
    private String  placeRegion;
    private String  placeCountry;
    private BigDecimal placeLat;
    private BigDecimal placeLng;
    private String  bookingUrl;


    private transient List<WeblogCategory> weblogCategories = new ArrayList<>();

    private transient List<MediaFileDirectory> mediaFileDirectories = new ArrayList<>();

    private transient Set<String> relatedWeblogIds = new HashSet<>();

    /**
     * Whether {@code handle} is made of the characters a weblog handle may
     * hold: letters, digits and underscore, at least one. The one copy of the
     * rule the weblog store and every by-handle lookup apply; the site space's
     * handle is let through by name where it is accepted.
     */
    public static boolean hasHandleCharacters(String handle) {
        return handle != null && !handle.isEmpty()
                && handle.chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '_');
    }

    public Weblog() {
    }
    
    public Weblog(
            String handle,
            String creator,
            String name,
            String desc,
            String email,
            String editorTheme,
            String locale,
            String timeZone) {
        
        this.handle = handle;
        this.creator = creator;
        this.name = name;
        this.tagline = desc;
        this.emailAddress = email;
        this.editorTheme = editorTheme;
        this.locale = locale;
        this.timeZone = timeZone;
    }
    
    //------------------------------------------------------- Good citizenship

    @Override
    public String toString() {
        return  "{" + getId() + ", " + getHandle()
        + ", " + getName() + ", " + getEmailAddress()
        + ", " + getLocale() + ", " + getTimeZone() + "}";
    }

    @Override
    public boolean equals(Object other) {
        if (other == this) {
            return true;
        }
        if (!(other instanceof Weblog)) {
            return false;
        }
        Weblog o = (Weblog)other;
        return new EqualsBuilder()
            .append(getHandle(), o.getHandle()) 
            .isEquals();
    }
    
    @Override
    public int hashCode() { 
        return new HashCodeBuilder()
            .append(getHandle())
            .toHashCode();
    } 
    
    /**
     * Id of the Website.
     */
    public String getId() {
        return this.id;
    }
    
    public void setId(String id) {
        this.id = id;
    }
    
    /**
     * Short URL safe string that uniquely identifies the website.
     */
    public String getHandle() {
        return this.handle;
    }
    
    public void setHandle(String handle) {
        this.handle = handle;
    }
    
    /**
     * Name of the Website.
     */
    public String getName() {
        return this.name;
    }
    
    public void setName(String name) {
        this.name = Utilities.removeHTML(name);
    }
    
    /**
     * Description
     *
     */
    public String getTagline() {
        return this.tagline;
    }
    
    public void setTagline(String tagline) {
        this.tagline = Utilities.removeHTML(tagline);
    }

    /**
     * True only for the one hidden, system-owned weblog that owns the site's
     * own pages. It is left out of every weblog listing by default.
     */
    public boolean isSiteSpace() {
        return this.siteSpace;
    }

    public void setSiteSpace(boolean siteSpace) {
        this.siteSpace = siteSpace;
    }

    /** The copyright notice of the site footer: plain text, null when the blog has none. */
    public String getCopyright() {
        return this.copyright;
    }

    public void setCopyright(String copyright) {
        this.copyright = copyright;
    }
    
    /**
     * Username of original creator of website.
     */
    public String getCreatorUserName() {
        return creator;
    }
    
    public void setCreatorUserName(String creatorUserName) {
        creator = creatorUserName;
    }

    public String getEmailAddress() {
        return this.emailAddress;
    }
    
    public void setEmailAddress(String emailAddress) {
        this.emailAddress = emailAddress;
    }
    
    /**
     * EditorTheme of the Website.
     */
    public String getEditorTheme() {
        return this.editorTheme;
    }
    
    public void setEditorTheme(String editorTheme) {
        this.editorTheme = editorTheme;
    }
    
    /**
     * Locale of the Website.
     */
    public String getLocale() {
        return this.locale;
    }
    
    public void setLocale(String locale) {
        this.locale = locale;
    }
    
    /**
     * Timezone of the Website.
     */
    public String getTimeZone() {
        return this.timeZone;
    }
    
    public void setTimeZone(String timeZone) {
        this.timeZone = timeZone;
    }
    
    public Date getDateCreated() {
        if (dateCreated == null) {
            return null;
        } else {
            return (Date)dateCreated.clone();
        }
    }

    public void setDateCreated(final Date date) {
        if (date != null) {
            dateCreated = (Date)date.clone();
        } else {
            dateCreated = null;
        }
    }

    /**
     * A new instance carrying every persistent field of this weblog, id
     * included. The category list is a new list, so adding to the copy's never
     * touches this weblog's. Used for theme-preview clones.
     */
    public Weblog copy() {
        Weblog copy = EntityIds.materialise(Weblog::new);
        copy.setData(this);
        return copy;
    }

    /**
     * Set bean properties based on other bean: the copy semantics of
     * {@link #copy()}, onto this instance.
     */
    public void setData(Weblog other) {
        
        this.setId(other.getId());
        this.setName(other.getName());
        this.setHandle(other.getHandle());
        this.setTagline(other.getTagline());
        this.setCopyright(other.getCopyright());
        this.setCreatorUserName(other.getCreatorUserName());
        this.setEmailAddress(other.getEmailAddress());
        this.setEditorTheme(other.getEditorTheme());
        this.setLocale(other.getLocale());
        this.setTimeZone(other.getTimeZone());
        this.setVisible(other.getVisible());
        this.setDateCreated(other.getDateCreated());
        this.setEntryDisplayCount(other.getEntryDisplayCount());
        this.setActive(other.getActive());
        this.setCommentsEnabled(other.getCommentsEnabled());
        this.setCommentNotify(other.getCommentNotify());
        this.setShowMoreFromSite(other.getShowMoreFromSite());
        this.setShareRowEnabled(other.getShareRowEnabled());
        this.setEntryOrder(other.getEntryOrder());
        this.setPageWidth(other.getPageWidth());
        this.setSitePalette(other.getSitePalette());
        this.setSiteTypePair(other.getSiteTypePair());
        this.setSiteHeader(other.getSiteHeader());
        this.setSiteDensity(other.getSiteDensity());
        this.setSiteImages(other.getSiteImages());
        this.setSiteLogoId(other.getSiteLogoId());
        this.setFaviconId(other.getFaviconId());
        this.setFrontPageId(other.getFrontPageId());
        this.setPrivacyPageId(other.getPrivacyPageId());
        this.setLastModified(other.getLastModified());
        this.setWeblogCategories(new ArrayList<>(other.getWeblogCategories()));
        this.setSiteSpace(other.isSiteSpace());
        this.setCustomDomain(other.getCustomDomain());
        this.setAbout(other.getAbout());
        this.setIconPath(other.getIconPath());
        this.setBusiness(other.getBusiness());
        this.setPlaceType(other.getPlaceType());
        this.setPlaceLocality(other.getPlaceLocality());
        this.setPlaceRegion(other.getPlaceRegion());
        this.setPlaceCountry(other.getPlaceCountry());
        this.setPlaceLat(other.getPlaceLat());
        this.setPlaceLng(other.getPlaceLng());
        this.setBookingUrl(other.getBookingUrl());
        this.setNewsletterListUuid(other.getNewsletterListUuid());
        this.setNewsletterAutoSince(other.getNewsletterAutoSince());
        this.setRelatedWeblogIds(new HashSet<>(other.getRelatedWeblogIds()));
    }
    
    
    /**
     * Parse locale value and instantiate a Locale object,
     * otherwise return default Locale.
     *
     * @return Locale
     */
    public Locale getLocaleInstance() {
        return I18nUtils.toLocale(getLocale());
    }
    
    
    /**
     * Return TimeZone instance for value of timeZone,
     * otherwise return system default instance.
     * @return TimeZone
     */
    public TimeZone getTimeZoneInstance() {
        if (getTimeZone() == null) {
            this.setTimeZone( TimeZone.getDefault().getID() );
        }
        return TimeZone.getTimeZone(getTimeZone());
    }
    
    public int getEntryDisplayCount() {
        return entryDisplayCount;
    }
    
    public void setEntryDisplayCount(int entryDisplayCount) {
        this.entryDisplayCount = entryDisplayCount;
    }
    
    /**
     * Set to FALSE to disable and hide this weblog from public view.
     */
    public Boolean getVisible() {
        return this.visible;
    }
    
    public void setVisible(Boolean visible) {
        this.visible = visible;
    }
    
    /**
     * Set to FALSE to exclude this weblog from community areas such as the
     * front page and the planet page.
     */
    public Boolean getActive() {
        return active;
    }
    
    public void setActive(Boolean active) {
        this.active = active;
    }

    /** True when signed-in readers may comment on this weblog's entries. */
    public Boolean getCommentsEnabled() {
        return commentsEnabled;
    }

    public void setCommentsEnabled(Boolean commentsEnabled) {
        this.commentsEnabled = commentsEnabled;
    }

    /** True to email the owner when a comment arrives. */
    public Boolean getCommentNotify() {
        return commentNotify;
    }

    public void setCommentNotify(Boolean commentNotify) {
        this.commentNotify = commentNotify;
    }

    /** Whether this blog shows the "more from the site" block; null reads as true everywhere. */
    public Boolean getShowMoreFromSite() {
        return showMoreFromSite;
    }

    public void setShowMoreFromSite(Boolean showMoreFromSite) {
        this.showMoreFromSite = showMoreFromSite;
    }

    /**
     * Whether this blog renders as a site (sites phase 1): it has a custom
     * domain, and is not the site space. A site's pages carry none of the
     * platform's pieces (site bar, account links, reader controls, other
     * blogs). A pure function of the weblog, never the request, so the page
     * cache, which keys on the handle, stays right; a change of domain bumps
     * {@code lastModified} like any other setting.
     */
    public boolean hasSiteChrome() {
        return !isSiteSpace() && customDomain != null && !customDomain.isBlank();
    }

    /**
     * Whether a page of this blog may show other blogs' posts (Nearby, search,
     * more from the site): never on a site, otherwise as the blog's "more
     * from the site" setting says (null reads as true).
     */
    public boolean mayShowOtherBlogs() {
        return !hasSiteChrome() && !Boolean.FALSE.equals(showMoreFromSite);
    }

    /**
     * The ids of the blogs this blog names as related (spec 2026-12-17): its
     * post pages may offer fitting posts of those blogs. One-way, never itself.
     * An id whose blog has since been deleted can linger in a cached copy
     * (the database cascade does not reach it); every reader ignores an id
     * that resolves to no blog. Kept as EclipseLink sets it, so a load does not
     * read the collection until something asks for it.
     */
    public Set<String> getRelatedWeblogIds() {
        return relatedWeblogIds;
    }

    public void setRelatedWeblogIds(Set<String> relatedWeblogIds) {
        this.relatedWeblogIds = relatedWeblogIds;
    }

    /**
     * Whether a post page ends with the share row (the showAfterEntry macro);
     * null reads as true everywhere. Nearby and Keep reading do not depend on it.
     */
    public Boolean getShareRowEnabled() {
        return shareRowEnabled;
    }

    public void setShareRowEnabled(Boolean shareRowEnabled) {
        this.shareRowEnabled = shareRowEnabled;
    }

    /** The stored listing order, NEWEST or OLDEST (a hand-edited value reads as NEWEST via {@link #entryOrder()}). */
    public String getEntryOrder() {
        return entryOrder;
    }

    public void setEntryOrder(String entryOrder) {
        this.entryOrder = entryOrder;
    }

    /**
     * The id of the page this blog's root shows instead of the post list, or
     * null (the root lists posts). A plain id, not a relationship: pojos hold
     * no business-tier type. The page manager clears it when that page stops
     * being PUBLISHED or is removed.
     */
    public String getFrontPageId() {
        return frontPageId;
    }

    public void setFrontPageId(String frontPageId) {
        this.frontPageId = frontPageId;
    }

    /**
     * The id of the page this blog's footer links as its privacy policy, or
     * null (the footer falls back to the install's {@code site.privacy.page}).
     * A plain id, not a relationship: pojos hold no business-tier type. Unlike
     * the front page, nothing clears it when that page is unpublished or
     * trashed: the link is resolved when the page renders ({@code Colophon})
     * and returns with its page. Only the page's removal clears it.
     */
    public String getPrivacyPageId() {
        return privacyPageId;
    }

    public void setPrivacyPageId(String privacyPageId) {
        this.privacyPageId = privacyPageId;
    }

    /**
     * Whether this blog's root shows its front page instead of the post list:
     * exactly when a front page is named. Never for the site space, whose
     * root belongs to the site front door ({@code FrontDoor}). The request
     * path still falls back to the post list when the id does not resolve to
     * a published page of this blog.
     */
    public boolean hasFrontDoor() {
        return frontPageId != null && !isSiteSpace();
    }

    /** The listing order to use: the stored value, newest first when null, blank or unknown. */
    public EntryOrder entryOrder() {
        return EntryOrder.of(entryOrder);
    }

    /** The stored page width, STANDARD or WIDE (a hand-edited value reads as WIDE via {@link #pageWidth()}). */
    public String getPageWidth() {
        return pageWidth;
    }

    public void setPageWidth(String pageWidth) {
        this.pageWidth = pageWidth;
    }

    /** The page width to render: the stored value, WIDE when null, blank or unknown. */
    public PageWidth pageWidth() {
        return PageWidth.of(pageWidth);
    }

    // CPD-OFF -- the pojo and its form bean name the same six site-look fields;
    // the accessors are that list written twice (see WeblogEntry's CPD-OFF).
    /** The site theme's palette name (a hand-edited value reads as the default via {@link #siteSettings()}). */
    public String getSitePalette() {
        return sitePalette;
    }

    public void setSitePalette(String sitePalette) {
        this.sitePalette = sitePalette;
    }

    /** The site theme's type pair name. */
    public String getSiteTypePair() {
        return siteTypePair;
    }

    public void setSiteTypePair(String siteTypePair) {
        this.siteTypePair = siteTypePair;
    }

    /** The site theme's header style name. */
    public String getSiteHeader() {
        return siteHeader;
    }

    public void setSiteHeader(String siteHeader) {
        this.siteHeader = siteHeader;
    }

    /** The site theme's density name. */
    public String getSiteDensity() {
        return siteDensity;
    }

    public void setSiteDensity(String siteDensity) {
        this.siteDensity = siteDensity;
    }

    /** The site theme's image treatment name. */
    public String getSiteImages() {
        return siteImages;
    }

    public void setSiteImages(String siteImages) {
        this.siteImages = siteImages;
    }

    /** The media id of the site theme's logo, or null for the text wordmark. */
    public String getSiteLogoId() {
        return siteLogoId;
    }

    public void setSiteLogoId(String siteLogoId) {
        this.siteLogoId = siteLogoId;
    }

    /** The id of this blog's public image used as the site favicon, or null for the platform's. */
    public String getFaviconId() {
        return faviconId;
    }

    public void setFaviconId(String faviconId) {
        this.faviconId = faviconId;
    }
    // CPD-ON

    /** The site look to render: every stored value read leniently, unknown ones as their default. */
    public SiteSettings siteSettings() {
        return new SiteSettings(SiteSettings.Palette.of(sitePalette), SiteSettings.TypePair.of(siteTypePair),
                SiteSettings.HeaderStyle.of(siteHeader), SiteSettings.Density.of(siteDensity),
                SiteSettings.ImageStyle.of(siteImages));
    }
    
    /**
     * The last time any visible part of this weblog was modified.
     * This includes a change to weblog settings, entries, themes, templates,
     * categories, etc.
     */
    public Date getLastModified() {
        return lastModified;
    }

    public void setLastModified(Date lastModified) {
        this.lastModified = lastModified;
    }

    /**
     * Records a visible change: moves {@code lastModified} to now, or one
     * millisecond past its current value when the clock has not moved past
     * it. Strictly forward, always: page, feed and sitemap caches expire
     * only by comparing against this stamp, so two changes stamped in the
     * same millisecond would let a document cached between them outlive the
     * second. One millisecond is the column's own precision
     * ({@code timestamp(3)}), so the step survives the round trip.
     */
    public void touchLastModified() {
        long now = System.currentTimeMillis();
        long next = lastModified == null ? now : Math.max(now, lastModified.getTime() + 1);
        setLastModified(new Date(next));
    }

    // getURL()/getAbsoluteURL() used to live here, reaching the URLStrategy
    // through the static service locator from inside a getter. They are built
    // by whoever holds the strategy now: WeblogWrapper.getURL()/getAbsoluteURL()
    // for templates and ReaderPageUrls.weblog()/weblogAbsolute() for the admin JSPs.

    /**
     * The path under the weblog's resources to an icon image.
     */
    public String getIconPath() {
        return iconPath;
    }

    public void setIconPath(String iconPath) {
        this.iconPath = iconPath;
    }

    /**
     * The Listmonk list UUID this weblog's subscribe form feeds. Null or
     * blank disables the subscribe form for this weblog; Pressroom stores no
     * subscriber data itself.
     */
    public String getNewsletterListUuid() {
        return newsletterListUuid;
    }

    public void setNewsletterListUuid(String newsletterListUuid) {
        this.newsletterListUuid = newsletterListUuid;
    }

    /**
     * When this weblog was set to email its new posts to the list automatically; null when it is not. A post
     * published before then is never mailed on its own.
     */
    public Timestamp getNewsletterAutoSince() {
        return newsletterAutoSince;
    }

    public void setNewsletterAutoSince(Timestamp newsletterAutoSince) {
        this.newsletterAutoSince = newsletterAutoSince;
    }

    /** Whether new posts are emailed to the list automatically. */
    public boolean isNewsletterAuto() {
        return newsletterAutoSince != null;
    }

    /**
     * Whether this blog's pages carry the reader subscribe form: exactly when
     * a newsletter list is set. The one statement of that rule: the
     * showSubscribeForm macro renders on it and blog settings reports it
     * ({@code SubscribeFormStatus}), so the two cannot disagree.
     */
    public boolean isSubscribeFormShown() {
        return newsletterListUuid != null && !newsletterListUuid.isEmpty();
    }

    /**
     * The hostname this weblog is served at, or null to be served under
     * /<handle>/ on the site host. Stored lowercased; see
     * WeblogConfigController for the validation, and VirtualHostRegistry for
     * how it is resolved on a request.
     */
    public String getCustomDomain() {
        return customDomain;
    }

    public void setCustomDomain(String customDomain) {
        this.customDomain = customDomain;
    }

    /** The business this blog belongs to, or null. */
    public Business getBusiness() {
        return business;
    }

    public void setBusiness(Business business) {
        this.business = business;
    }

    /** Null, or the schema.org place type ("LodgingBusiness"). */
    public String getPlaceType() {
        return placeType;
    }

    public void setPlaceType(String placeType) {
        this.placeType = placeType;
    }

    public String getPlaceLocality() {
        return placeLocality;
    }

    public void setPlaceLocality(String placeLocality) {
        this.placeLocality = placeLocality;
    }

    public String getPlaceRegion() {
        return placeRegion;
    }

    public void setPlaceRegion(String placeRegion) {
        this.placeRegion = placeRegion;
    }

    /** ISO 3166-1 alpha-2 country code. */
    public String getPlaceCountry() {
        return placeCountry;
    }

    public void setPlaceCountry(String placeCountry) {
        this.placeCountry = placeCountry;
    }

    public BigDecimal getPlaceLat() {
        return placeLat;
    }

    /**
     * Kept to two decimals (about 1 km), HALF_UP; null stays null. A value
     * whose scale is outside [{@value #MIN_COORDINATE_SCALE},
     * {@value #MAX_COORDINATE_SCALE}] is refused with an
     * IllegalArgumentException: rounding "1E-100000000" computes a power of
     * ten with a hundred million digits and holds the thread for seconds.
     */
    public void setPlaceLat(BigDecimal placeLat) {
        this.placeLat = toTwoPlaces(placeLat);
    }

    public BigDecimal getPlaceLng() {
        return placeLng;
    }

    /** As {@link #setPlaceLat(BigDecimal)}. */
    public void setPlaceLng(BigDecimal placeLng) {
        this.placeLng = toTwoPlaces(placeLng);
    }

    private static final int MIN_COORDINATE_SCALE = -10;
    private static final int MAX_COORDINATE_SCALE = 20;

    private static BigDecimal toTwoPlaces(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.scale() < MIN_COORDINATE_SCALE || value.scale() > MAX_COORDINATE_SCALE) {
            throw new IllegalArgumentException("coordinate scale out of range: " + value.scale());
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    /** This blog's booking link, overriding the business's. */
    public String getBookingUrl() {
        return bookingUrl;
    }

    public void setBookingUrl(String bookingUrl) {
        this.bookingUrl = bookingUrl;
    }

    /**
     * A description for the weblog (its purpose, authors, etc.)
     *
     * This field is meant to hold a paragraph describing the weblog, in contrast
     * to the short sentence or two 'description' attribute meant for blog taglines
     * and HTML header META description tags.
     *
     */
    public String getAbout() {
        return about;
    }

    public void setAbout(String about) {
        this.about = Utilities.removeHTML(about);
    }
    
    
    
    /**
     * Add a category to this weblog.
     */
    public void addCategory(WeblogCategory category) {

        // make sure category is not null
        if(category == null || category.getName() == null) {
            throw new IllegalArgumentException("Category cannot be null and must have a valid name");
        }

        // make sure we don't already have a category with that name
        if(hasCategory(category.getName())) {
            throw new IllegalArgumentException("Duplicate category name '"+category.getName()+"'");
        }

        // add it to our list of child categories
        getWeblogCategories().add(category);
    }

    public List<WeblogCategory> getWeblogCategories() {
        return weblogCategories;
    }

    public void setWeblogCategories(List<WeblogCategory> cats) {
        this.weblogCategories = cats;
    }

    public boolean hasCategory(String name) {
        for (WeblogCategory cat : getWeblogCategories()) {
            if(name.equals(cat.getName())) {
                return true;
            }
        }
        return false;
    }

    public List<MediaFileDirectory> getMediaFileDirectories() {
        return mediaFileDirectories;
    }

    public void setMediaFileDirectories(List<MediaFileDirectory> mediaFileDirectories) {
        this.mediaFileDirectories = mediaFileDirectories;
    }

    /**
     * Indicates whether this weblog contains the specified media file directory
     *
     * @param name directory name
     *
     * @return true if directory is present, false otherwise.
     */
    public boolean hasMediaFileDirectory(String name) {
        for (MediaFileDirectory directory : this.getMediaFileDirectories()) {
            if (directory.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    public MediaFileDirectory getMediaFileDirectory(String name) {
        for (MediaFileDirectory dir : this.getMediaFileDirectories()) {
            if (name.equals(dir.getName())) {
                return dir;
            }
        }
        return null;
    }

}
