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

package com.wikantik.pressroom.ui.controllers.editor;

import org.apache.commons.lang3.StringUtils;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.pojos.Business;
import com.wikantik.pressroom.pojos.EntryOrder;
import com.wikantik.pressroom.pojos.PageWidth;
import com.wikantik.pressroom.pojos.SiteSettings;
import com.wikantik.pressroom.pojos.Weblog;


/**
 * Bean used to manage data submitted to WeblogConfig action.
 */
public class WeblogConfigBean {
    
    private String handle;
    private String name;
    private String tagline;
    private String copyright;
    private String emailAddress;
    private String locale;
    private String timeZone;
    private int entryDisplayCount = 15;
    private boolean active;
    private boolean commentsEnabled;
    private boolean commentNotify;
    private boolean showMoreFromSite;
    private boolean shareRowEnabled;
    private String entryOrder = EntryOrder.NEWEST.name();
    private String pageWidth = PageWidth.WIDE.name();
    private String sitePalette = SiteSettings.Palette.CHALK.name();
    private String siteTypePair = SiteSettings.TypePair.SYSTEM.name();
    private String siteHeader = SiteSettings.HeaderStyle.INLINE.name();
    private String siteDensity = SiteSettings.Density.COMFORTABLE.name();
    private String siteImages = SiteSettings.ImageStyle.ROUNDED.name();
    private String siteLogo;
    private String favicon;
    private String icon;
    private String about;

    private String newsletterListUuid;
    private boolean newsletterAuto;
    private String customDomain;

    private String businessId;
    /** The page shown at the blog root; blank is the post list. */
    private String frontPageId;
    private String privacyPageId;
    private String placeType;
    private String placeLocality;
    private String placeRegion;
    private String placeCountry;
    // Latitude and longitude arrive as text so a typo is a field error on the
    // form, not a binding failure that never reaches the controller.
    private String placeLat;
    private String placeLng;
    private String bookingUrl;
    /**
     * Handles of the blogs this blog names as related; null when the bean was
     * filled without a weblog manager ({@link #copyFrom(Weblog)}), and then a
     * save leaves the stored list alone.
     */
    private List<String> relatedBlogs;


    public String getHandle() {
        return this.handle;
    }
    
    public void setHandle( String handle ) {
        this.handle = handle;
    }
    
    public String getName() {
        return this.name;
    }
    
    public void setName( String name ) {
        this.name = name;
    }
    
    public String getTagline() {
        return this.tagline;
    }
    
    public void setTagline( String tagline ) {
        this.tagline = tagline;
    }

    public String getCopyright() {
        return this.copyright;
    }

    public void setCopyright( String copyright ) {
        this.copyright = copyright;
    }
    
    public String getEmailAddress() {
        return this.emailAddress;
    }
    
    public void setEmailAddress( String emailAddress ) {
        this.emailAddress = emailAddress;
    }
    
    public String getLocale() {
        return this.locale;
    }
    
    public void setLocale( String locale ) {
        this.locale = locale;
    }
    
    public String getTimeZone() {
        return this.timeZone;
    }
    
    public void setTimeZone( String timeZone ) {
        this.timeZone = timeZone;
    }
    
    public int getEntryDisplayCount() {
        return this.entryDisplayCount;
    }
    
    public void setEntryDisplayCount( int entryDisplayCount ) {
        this.entryDisplayCount = entryDisplayCount;
    }
    
    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public String getAbout() {
        return about;
    }

    public void setAbout(String about) {
        this.about = about;
    }
    
    public boolean getCommentsEnabled() {
        return commentsEnabled;
    }

    public void setCommentsEnabled(boolean commentsEnabled) {
        this.commentsEnabled = commentsEnabled;
    }

    public boolean getCommentNotify() {
        return commentNotify;
    }

    public void setCommentNotify(boolean commentNotify) {
        this.commentNotify = commentNotify;
    }

    public boolean getShowMoreFromSite() {
        return showMoreFromSite;
    }

    public void setShowMoreFromSite(boolean showMoreFromSite) {
        this.showMoreFromSite = showMoreFromSite;
    }

    /** NEWEST or OLDEST; a value no rule has judged yet when it comes from a request. */
    public String getEntryOrder() {
        return entryOrder;
    }

    public void setEntryOrder(String entryOrder) {
        this.entryOrder = entryOrder;
    }

    // CPD-OFF -- the form bean and the pojo name the same six site-look fields;
    // the accessors are that list written twice (see WeblogEntry's CPD-OFF).
    /** The site theme's palette name; a value no rule has judged yet when it comes from a request. */
    public String getSitePalette() {
        return sitePalette;
    }

    public void setSitePalette(String sitePalette) {
        this.sitePalette = sitePalette;
    }

    public String getSiteTypePair() {
        return siteTypePair;
    }

    public void setSiteTypePair(String siteTypePair) {
        this.siteTypePair = siteTypePair;
    }

    public String getSiteHeader() {
        return siteHeader;
    }

    public void setSiteHeader(String siteHeader) {
        this.siteHeader = siteHeader;
    }

    public String getSiteDensity() {
        return siteDensity;
    }

    public void setSiteDensity(String siteDensity) {
        this.siteDensity = siteDensity;
    }

    public String getSiteImages() {
        return siteImages;
    }

    public void setSiteImages(String siteImages) {
        this.siteImages = siteImages;
    }

    public String getSiteLogo() {
        return siteLogo;
    }

    public void setSiteLogo(String siteLogo) {
        this.siteLogo = siteLogo;
    }

    public String getFavicon() {
        return favicon;
    }

    public void setFavicon(String favicon) {
        this.favicon = favicon;
    }
    // CPD-ON

    /** STANDARD or WIDE; a value no rule has judged yet when it comes from a request. */
    public String getPageWidth() {
        return pageWidth;
    }

    public void setPageWidth(String pageWidth) {
        this.pageWidth = pageWidth;
    }

    public boolean getShareRowEnabled() {
        return shareRowEnabled;
    }

    public void setShareRowEnabled(boolean shareRowEnabled) {
        this.shareRowEnabled = shareRowEnabled;
    }

    public boolean getActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public String getNewsletterListUuid() {
        return newsletterListUuid;
    }

    public void setNewsletterListUuid(String newsletterListUuid) {
        this.newsletterListUuid = newsletterListUuid;
    }

    /** Whether new posts are emailed to the list automatically. */
    public boolean isNewsletterAuto() {
        return newsletterAuto;
    }

    public void setNewsletterAuto(boolean newsletterAuto) {
        this.newsletterAuto = newsletterAuto;
    }

    public String getCustomDomain() {
        return customDomain;
    }

    public void setCustomDomain(String customDomain) {
        this.customDomain = customDomain;
    }

    public String getFrontPageId() {
        return frontPageId;
    }

    public void setFrontPageId(String frontPageId) {
        this.frontPageId = frontPageId;
    }

    public String getPrivacyPageId() {
        return privacyPageId;
    }

    public void setPrivacyPageId(String privacyPageId) {
        this.privacyPageId = privacyPageId;
    }

    public String getBusinessId() {
        return businessId;
    }

    public void setBusinessId(String businessId) {
        this.businessId = businessId;
    }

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

    public String getPlaceCountry() {
        return placeCountry;
    }

    public void setPlaceCountry(String placeCountry) {
        this.placeCountry = placeCountry;
    }

    public String getPlaceLat() {
        return placeLat;
    }

    public void setPlaceLat(String placeLat) {
        this.placeLat = placeLat;
    }

    public String getPlaceLng() {
        return placeLng;
    }

    public void setPlaceLng(String placeLng) {
        this.placeLng = placeLng;
    }

    public String getBookingUrl() {
        return bookingUrl;
    }

    public void setBookingUrl(String bookingUrl) {
        this.bookingUrl = bookingUrl;
    }

    public List<String> getRelatedBlogs() {
        return relatedBlogs;
    }

    public void setRelatedBlogs(List<String> relatedBlogs) {
        this.relatedBlogs = relatedBlogs == null ? null : new ArrayList<>(relatedBlogs);
    }

    /**
     * The handles of the blogs {@code weblog} names as related, in handle
     * order, as the settings show them: an id whose blog was deleted is left
     * out, since the weblog may be a cached copy read before the delete.
     */
    public static List<String> relatedHandles(Weblog weblog, WeblogManager weblogs) throws WebloggerException {
        List<String> handles = new ArrayList<>();
        for (String id : weblog.getRelatedWeblogIds()) {
            Weblog related = weblogs.getWeblog(id);
            if (related != null) {
                handles.add(related.getHandle());
            }
        }
        Collections.sort(handles);
        return handles;
    }

    /** As {@link #copyFrom(Weblog)}, and also the related blogs, by handle ({@link #relatedHandles}). */
    public void copyFrom(Weblog dataHolder, WeblogManager weblogs) throws WebloggerException {
        copyFrom(dataHolder);
        this.relatedBlogs = relatedHandles(dataHolder, weblogs);
    }

    public void copyFrom(Weblog dataHolder) {
        
        this.handle = dataHolder.getHandle();
        this.name = dataHolder.getName();
        this.tagline = dataHolder.getTagline();
        this.copyright = dataHolder.getCopyright();
        this.emailAddress = dataHolder.getEmailAddress();
        this.locale = dataHolder.getLocale();
        this.timeZone = dataHolder.getTimeZone();
        this.entryDisplayCount = dataHolder.getEntryDisplayCount();
        setActive(dataHolder.getActive());
        setCommentsEnabled(Boolean.TRUE.equals(dataHolder.getCommentsEnabled()));
        setCommentNotify(!Boolean.FALSE.equals(dataHolder.getCommentNotify()));
        setShowMoreFromSite(!Boolean.FALSE.equals(dataHolder.getShowMoreFromSite()));
        setShareRowEnabled(!Boolean.FALSE.equals(dataHolder.getShareRowEnabled()));
        setEntryOrder(dataHolder.entryOrder().name());
        setPageWidth(dataHolder.pageWidth().name());
        setSitePalette(dataHolder.siteSettings().palette().name());
        setSiteTypePair(dataHolder.siteSettings().typePair().name());
        setSiteHeader(dataHolder.siteSettings().header().name());
        setSiteDensity(dataHolder.siteSettings().density().name());
        setSiteImages(dataHolder.siteSettings().images().name());
        this.siteLogo = dataHolder.getSiteLogoId();
        this.favicon = dataHolder.getFaviconId();
        this.newsletterListUuid = dataHolder.getNewsletterListUuid();
        this.newsletterAuto = dataHolder.isNewsletterAuto();
        this.customDomain = dataHolder.getCustomDomain();
        setIcon(dataHolder.getIconPath());
        setAbout(dataHolder.getAbout());
        this.frontPageId = dataHolder.getFrontPageId();
        this.privacyPageId = dataHolder.getPrivacyPageId();
        this.businessId = dataHolder.getBusiness() == null ? null : dataHolder.getBusiness().getId();
        this.placeType = dataHolder.getPlaceType();
        this.placeLocality = dataHolder.getPlaceLocality();
        this.placeRegion = dataHolder.getPlaceRegion();
        this.placeCountry = dataHolder.getPlaceCountry();
        this.placeLat = dataHolder.getPlaceLat() == null ? null : dataHolder.getPlaceLat().toPlainString();
        this.placeLng = dataHolder.getPlaceLng() == null ? null : dataHolder.getPlaceLng().toPlainString();
        this.bookingUrl = dataHolder.getBookingUrl();
    }
    
    
    public void copyTo(Weblog dataHolder) {
        dataHolder.setName(this.name);
        dataHolder.setTagline(this.tagline);
        dataHolder.setCopyright(StringUtils.trimToNull(this.copyright));
        dataHolder.setEmailAddress(this.emailAddress);
        dataHolder.setLocale(this.locale);
        dataHolder.setTimeZone(this.timeZone);
        dataHolder.setEntryDisplayCount(this.entryDisplayCount);
        dataHolder.setActive(this.getActive());
        dataHolder.setCommentsEnabled(this.getCommentsEnabled());
        dataHolder.setCommentNotify(this.getCommentNotify());
        dataHolder.setShowMoreFromSite(this.getShowMoreFromSite());
        dataHolder.setShareRowEnabled(this.getShareRowEnabled());
        dataHolder.setEntryOrder(EntryOrder.parse(this.entryOrder).orElse(EntryOrder.NEWEST).name());
        dataHolder.setPageWidth(PageWidth.of(this.pageWidth).name());
        dataHolder.setSitePalette(SiteSettings.Palette.of(this.sitePalette).name());
        dataHolder.setSiteTypePair(SiteSettings.TypePair.of(this.siteTypePair).name());
        dataHolder.setSiteHeader(SiteSettings.HeaderStyle.of(this.siteHeader).name());
        dataHolder.setSiteDensity(SiteSettings.Density.of(this.siteDensity).name());
        dataHolder.setSiteImages(SiteSettings.ImageStyle.of(this.siteImages).name());
        dataHolder.setSiteLogoId(StringUtils.trimToNull(this.siteLogo));
        dataHolder.setFaviconId(StringUtils.trimToNull(this.favicon));
        dataHolder.setFrontPageId(StringUtils.trimToNull(this.frontPageId));
        dataHolder.setPrivacyPageId(StringUtils.trimToNull(this.privacyPageId));
        dataHolder.setIconPath(getIcon());
        dataHolder.setAbout(getAbout());
        dataHolder.setNewsletterListUuid(StringUtils.trimToNull(this.newsletterListUuid));
        if (this.newsletterAuto != dataHolder.isNewsletterAuto()) {
            // Only what is published from this moment on is mailed.
            dataHolder.setNewsletterAutoSince(this.newsletterAuto ? new Timestamp(System.currentTimeMillis()) : null);
        }
        dataHolder.setCustomDomain(StringUtils.trimToNull(this.customDomain));
        dataHolder.setPlaceType(StringUtils.trimToNull(this.placeType));
        dataHolder.setPlaceLocality(StringUtils.trimToNull(this.placeLocality));
        dataHolder.setPlaceRegion(StringUtils.trimToNull(this.placeRegion));
        String country = StringUtils.trimToNull(this.placeCountry);
        dataHolder.setPlaceCountry(country == null ? null : country.toUpperCase(java.util.Locale.ROOT));
        dataHolder.setPlaceLat(toDecimal(this.placeLat));
        dataHolder.setPlaceLng(toDecimal(this.placeLng));
        dataHolder.setBookingUrl(StringUtils.trimToNull(this.bookingUrl));
    }

    /**
     * As {@link #copyTo(Weblog)}, and also resolves {@code businessId} and the
     * related blogs through the managers: blank clears the business, an
     * unknown business id is a {@link WebloggerException} so a stale form can
     * never silently unlink one. A related handle that no longer resolves is
     * skipped: the rules have already accepted the list, and a blog deleted
     * since is simply no longer named, not a failed save. The related blogs replace the
     * stored ids, so an id whose blog was deleted, which a cached weblog may
     * still hold, is dropped: kept, it would linger in the cache, and written
     * back, its foreign key would fail the whole save.
     */
    public void copyTo(Weblog dataHolder, BusinessManager businesses, WeblogManager weblogs)
            throws WebloggerException {
        // Resolve first: a failed lookup must leave the weblog exactly as it was.
        String id = StringUtils.trimToNull(this.businessId);
        Business business = null;
        if (id != null) {
            business = businesses.getBusiness(id);
            if (business == null) {
                throw new WebloggerException("Unknown business " + id);
            }
        }
        Set<String> relatedIds = relatedBlogs == null ? null : relatedIds(relatedBlogs, weblogs);
        copyTo(dataHolder);
        dataHolder.setBusiness(business);
        if (relatedIds != null) {
            dataHolder.setRelatedWeblogIds(relatedIds);
        }
    }

    private static Set<String> relatedIds(List<String> handles, WeblogManager weblogs) throws WebloggerException {
        Set<String> ids = new HashSet<>();
        for (String handle : handles) {
            Weblog related = weblogs.getWeblogByHandle(handle, null);
            if (related != null) {
                ids.add(related.getId());
            }
        }
        return ids;
    }

    /**
     * A coordinate as typed: a plain decimal with an optional sign, at most three
     * integer digits (or none, as in ".5") and eight decimals. No exponent,
     * ever -- "1E-100000000" is numerically zero and would pass a range
     * check, but rounding it costs seconds of CPU.
     */
    private static final Pattern PLAIN_DECIMAL = Pattern.compile("^[+-]?(\\d{1,3}(\\.\\d{1,8})?|\\.\\d{1,8})$");

    /**
     * The number typed, or null when blank or not a plain decimal (validation
     * reports the latter). Checked against the pattern before any BigDecimal
     * is made, so no arithmetic ever sees an exponent.
     */
    public static BigDecimal toDecimal(String text) {
        String trimmed = StringUtils.trimToNull(text);
        if (trimmed == null || !PLAIN_DECIMAL.matcher(trimmed).matches()) {
            return null;
        }
        return new BigDecimal(trimmed);
    }
    


}
