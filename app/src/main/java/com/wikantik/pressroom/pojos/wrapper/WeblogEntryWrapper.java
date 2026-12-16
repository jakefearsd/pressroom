/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */

package com.wikantik.pressroom.pojos.wrapper;

import java.sql.Timestamp;
import java.util.List;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.LeadImages;
import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.PreviewURLStrategy;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.JsonLdType;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntryTagComparator;
import com.wikantik.pressroom.util.Excerpts;
import com.wikantik.pressroom.util.HTMLSanitizer;


/**
 * Pojo safety wrapper for WeblogEntry objects.
 */
public final class WeblogEntryWrapper {

    private static final Logger log = LoggerFactory.getLogger(WeblogEntryWrapper.class);

    // keep a reference to the wrapped pojo
    private final WeblogEntry pojo;
    
    // url strategy to use for any url building
    private final URLStrategy urlStrategy;

    // the business tier, for the lookups the template API needs
    private final Weblogger weblogger;

    // the published comments, looked up on first use (see getComments)
    private List<ReaderCommentWrapper> comments;
    
    
    // this is private so that we can force the use of the .wrap(pojo) method
    private WeblogEntryWrapper(WeblogEntry toWrap, URLStrategy strat, Weblogger weblogger) {
        this.pojo = toWrap;
        this.urlStrategy = strat;
        this.weblogger = weblogger;
    }
    
    
    /**
     * Wrap the given pojo if it is not null. The wrapper is the template API
     * and does its own lookups: it is handed the (possibly preview-aware)
     * {@link URLStrategy} every URL it emits must come from, and the business
     * tier it resolves related objects through -- never a static locator.
     */
    public static WeblogEntryWrapper wrap(WeblogEntry toWrap, URLStrategy strat, Weblogger weblogger) {
        if(toWrap != null) {
            return new WeblogEntryWrapper(toWrap, strat, weblogger);
        }
        return null;
    }
    
    
    public String getId() {
        return this.pojo.getId();
    }
    
    
    public WeblogCategoryWrapper getCategory() {
        return WeblogCategoryWrapper.wrap(this.pojo.getCategory(), urlStrategy, weblogger);
    }
    
    
    public List<WeblogCategoryWrapper> getCategories() {      
        return this.pojo.getCategories().stream()
                .map(cat -> WeblogCategoryWrapper.wrap(cat, urlStrategy, weblogger))
                .collect(Collectors.toList());
    }
    
    
    public WeblogWrapper getWebsite() {
        return WeblogWrapper.wrap(this.pojo.getWebsite(), urlStrategy, weblogger);
    }
    
    
    /**
     * The author, resolved by name through the tier this wrapper was given;
     * null (never an exception) when the name no longer resolves, so a
     * byline cannot break a page.
     */
    public UserWrapper getCreator() {
        try {
            return UserWrapper.wrap(weblogger.getUserManager()
                    .getUserByUserName(this.pojo.getCreatorUserName()));
        } catch (Exception e) {
            log.error("ERROR fetching user object for username: {}", this.pojo.getCreatorUserName(), e);
            return null;
        }
    }
    
    
    public String getTitle() {
        return HTMLSanitizer.conditionallyToPlainText(this.pojo.getTitle());
	}

    
    public String getSummary() {
        return HTMLSanitizer.conditionallySanitize(this.pojo.getSummary());
    }
    
    /**
     * Simply returns the same value that the pojo would have returned.
     */
    public String getText() {
        return HTMLSanitizer.conditionallySanitize(this.pojo.getText());
    }

    
    
    public String getAnchor() {
        return this.pojo.getAnchor();
    }
    
    
    public List<WeblogEntryAttributeWrapper> getEntryAttributes() {
        return this.pojo.getEntryAttributes().stream()
                .map(WeblogEntryAttributeWrapper::wrap)
                .collect(Collectors.toList());
    }
    
    
    public String findEntryAttribute(String name) {
        return this.pojo.findEntryAttribute(name);
    }
    
    
    public Timestamp getPubTime() {
        return this.pojo.getPubTime();
    }
    
    
    public Timestamp getUpdateTime() {
        return this.pojo.getUpdateTime();
    }
    
    
    public PubStatus getStatus() {
        return this.pojo.getStatus();
    }
    
    
    public String getLink() {
        return this.pojo.getLink();
    }
    
    
    public Boolean getRightToLeft() {
        return this.pojo.getRightToLeft();
    }
    
    
    public Boolean getPinnedToMain() {
        return this.pojo.getPinnedToMain();
    }

    public Boolean getPinned() {
        return this.pojo.getPinned();
    }

    public String getStrandPageId() {
        return this.pojo.getStrandPageId();
    }

    public Integer getStrandPosition() {
        return this.pojo.getStrandPosition();
    }
    
    
    public String getLocale() {
        return this.pojo.getLocale();
    }
    
    
    public List<WeblogEntryTagWrapper> getTags() {
        return this.pojo.getTags().stream()
                .sorted(new WeblogEntryTagComparator()) // by name
                .map(tag -> WeblogEntryTagWrapper.wrap(tag, weblogger))
                .collect(Collectors.toList());
    }
    
    
    public String getTagsAsString() {
        return this.pojo.getTagsAsString();
    }


    public String formatPubTime(String pattern) {
        return this.pojo.formatPubTime(pattern);
    }
    
    
    public String formatUpdateTime(String pattern) {
        return this.pojo.formatUpdateTime(pattern);
    }
    
    
    /**
     * Absolute permalink, built from the strategy this wrapper was given --
     * so a theme preview links within the preview and the live site links to
     * itself, whichever strategy the caller installed.
     */
    public String getPermalink() {
        return urlStrategy.getWeblogEntryURL(this.pojo.getWebsite(), null, this.pojo.getAnchor(), true);
    }
    
    
    /**
     * @deprecated Use getPermalink() instead
     */
    @Deprecated
    @SuppressWarnings("deprecation")
    public String getPermaLink() {
        return this.pojo.getPermaLink();
    }


    public String getDisplayTitle() {
        return this.pojo.getDisplayTitle();
    }
    
    
    public String getRss09xDescription() {
        return this.pojo.getRss09xDescription();
    }
    
    
    public String getRss09xDescription(int maxLength) {
        return this.pojo.getRss09xDescription(maxLength);
    }


    /**
     * Whether this wrapper serves readers: everything but the preview
     * servlet, which wraps with the preview url strategy. A live render goes
     * through the entry-HTML cache; a preview of a draft or a theme must
     * neither be served from it nor leave anything in it.
     */
    private boolean isLive() {
        return !(urlStrategy instanceof PreviewURLStrategy);
    }


    public String getTransformedText() {
        EntryRenderer renderer = weblogger.getEntryRenderer();
        return isLive() ? renderer.cachedTransformedText(this.pojo) : renderer.transformedText(this.pojo);
    }
    
    
    public String getTransformedSummary() {
        EntryRenderer renderer = weblogger.getEntryRenderer();
        return isLive() ? renderer.cachedTransformedSummary(this.pojo) : renderer.transformedSummary(this.pojo);
    }
    
    
    public String displayContent(String readMoreLink) {
        EntryRenderer renderer = weblogger.getEntryRenderer();
        return isLive() ? renderer.cachedDisplayContent(this.pojo, readMoreLink)
                : renderer.displayContent(this.pojo, readMoreLink);
    }
    
    
    public String getDisplayContent() {
        return displayContent(null);
    }

	public String getSearchDescription() {
        return HTMLSanitizer.conditionallyToPlainText(this.pojo.getSearchDescription());
	}

    /**
     * The line of prose an entry list shows under this entry's title: the
     * author's own summary when there is one (unless it is the post's own
     * text cut off part-way, see {@link Excerpts#isClippedFrom}), else the
     * search description
     * (unless it is only the post's opening cut mid-sentence, see
     * {@link Excerpts#isCutFrom}), else the opening sentences of the post
     * (see {@link Excerpts#opening}).
     * Plain text, NOT escaped -- emit it through {@code $utils.escapeHTML},
     * the same as {@link #getSearchDescription()}.
     *
     * @return the excerpt, or null when the entry has nothing to show
     */
    public String getExcerpt() {
        EntryRenderer renderer = weblogger.getEntryRenderer();
        String summary = this.pojo.getSummary();
        if (summary != null && !summary.isBlank()) {
            // A summary with no words in it -- an image, say -- falls through,
            // and so does one that is the post's own text cut mid-word
            // ("...for a navigable harb"): what follows says it better.
            String text = Excerpts.plainText(getTransformedSummary());
            if (text != null && !Excerpts.isClippedFrom(text, plainText(renderer))) {
                return text;
            }
        }
        String description = getSearchDescription();
        // A description that is merely the opening cut mid-sentence ("...to
        // bring hygienic,.") is passed over: the opening, cut at a sentence, says it better.
        if (description != null && !description.isBlank()
                && !Excerpts.isCutFrom(description, plainText(renderer))) {
            return description;
        }
        return isLive() ? renderer.cachedOpening(this.pojo) : renderer.opening(this.pojo);
    }

    /** The post's words as plain text, kept beside the cached text for a reader's render. */
    private String plainText(EntryRenderer renderer) {
        return isLive() ? renderer.cachedPlainText(this.pojo) : renderer.plainText(this.pojo);
    }

    /** Words a reader reads in a minute, for {@link #getReadingMinutes()}. */
    static final int WORDS_PER_MINUTE = 230;

    /** Characters a reader reads in a minute in a script written without spaces. */
    static final int UNSPACED_CHARS_PER_MINUTE = 500;

    /**
     * How long the post takes to read, for a "N min read" line: see
     * {@link #readingMinutes(String)}.
     */
    public int getReadingMinutes() {
        return readingMinutes(plainText(weblogger.getEntryRenderer()));
    }

    /**
     * Minutes to read the text, rounded up, never under one. Words separated by
     * whitespace count at {@link #WORDS_PER_MINUTE}; each character of a script
     * written without spaces (Han, kana, Thai, Lao, Khmer, Myanmar) counts at
     * {@link #UNSPACED_CHARS_PER_MINUTE} and ends the word before it.
     */
    static int readingMinutes(String plainText) {
        if (plainText == null) {
            return 1;
        }
        long words = 0;
        long chars = 0;
        boolean inWord = false;
        int i = 0;
        while (i < plainText.length()) {
            int cp = plainText.codePointAt(i);
            i += Character.charCount(cp);
            if (isUnspaced(cp)) {
                chars++;
                inWord = false;
            } else if (Character.isWhitespace(cp)) {
                inWord = false;
            } else if (!inWord) {
                inWord = true;
                words++;
            }
        }
        // words/230 + chars/500 over the common denominator, rounded up, exactly
        long perMinute = (long) WORDS_PER_MINUTE * UNSPACED_CHARS_PER_MINUTE;
        long minutes = (words * UNSPACED_CHARS_PER_MINUTE + chars * WORDS_PER_MINUTE + perMinute - 1) / perMinute;
        return (int) Math.max(1, minutes);
    }

    private static boolean isUnspaced(int codePoint) {
        return switch (Character.UnicodeScript.of(codePoint)) {
            case HAN, HIRAGANA, KATAKANA, THAI, LAO, KHMER, MYANMAR -> true;
            default -> false;
        };
    }

    public String getFeaturedImageId() {
        return this.pojo.getFeaturedImageId();
    }

    /**
     * Resolves {@link #getFeaturedImageId()} to its {@link MediaFileWrapper},
     * or null if no featured image is set, or if the id no longer resolves
     * (the media file was deleted independently -- see the javadoc on
     * {@link WeblogEntry#getFeaturedImageId()}).
     */
    public MediaFileWrapper getFeaturedImage() {
        return resolveMediaFile(this.pojo.getFeaturedImageId());
    }

    /**
     * Whether the text already shows the featured image as a picture
     * ({@link LeadImages}). A theme that prints the featured image above the
     * post leaves it out then, so readers never see it twice (spec
     * 2026-11-07, pictures by default): with the first picture now the
     * featured image by default, that is the usual case, not a mistake.
     */
    public boolean isFeaturedImageInText() {
        String featured = this.pojo.getFeaturedImageId();
        return featured != null && LeadImages.mediaIds(this.pojo.getText()).contains(featured);
    }

    public String getMetaTitle() {
        return HTMLSanitizer.conditionallyToPlainText(this.pojo.getMetaTitle());
    }

    public String getOgImageId() {
        return this.pojo.getOgImageId();
    }

    /**
     * Resolves {@link #getOgImageId()} to its {@link MediaFileWrapper}, or
     * null if no distinct Open Graph image is set (callers fall back to
     * {@link #getFeaturedImage()}) or if the id no longer resolves.
     */
    public MediaFileWrapper getOgImage() {
        return resolveMediaFile(this.pojo.getOgImageId());
    }

    public String getCanonicalUrl() {
        return this.pojo.getCanonicalUrl();
    }

    public Boolean getNoindex() {
        return this.pojo.getNoindex();
    }

    public Boolean getCommentsClosed() {
        return this.pojo.getCommentsClosed();
    }

    /**
     * The permalink as a path under the context ({@code /pressroom/blog/entry/x},
     * or {@code /blog/entry/x} at the root context), from the same strategy as
     * {@link #getPermalink()}: where a reader who signs in to comment is sent
     * back to. Relative, so it never names a host.
     */
    public String getRelativePermalink() {
        return urlStrategy.getWeblogEntryURL(this.pojo.getWebsite(), null, this.pojo.getAnchor(), false);
    }

    /**
     * The entry's PUBLISHED top-level comments, oldest first, each with its
     * PUBLISHED reply (see {@link ReaderCommentWrapper#getReply()}).
     *
     * <p>Fetched once per wrapper, in the one query
     * {@code CommentManager.getPublishedForEntry} makes, and kept: the template
     * reads the list and its count, and a second lookup would be a second
     * query for the same answer. A display path: a lookup that fails shows no
     * comments, and is logged, rather than breaking the page.
     */
    public List<ReaderCommentWrapper> getComments() {
        if (comments == null) {
            comments = loadComments();
        }
        return comments;
    }

    /** How many PUBLISHED top-level comments the section lists: the heading's count. */
    public long getCommentCount() {
        return getComments().size();
    }

    private List<ReaderCommentWrapper> loadComments() {
        try {
            return weblogger.getCommentManager().getPublishedForEntry(this.pojo).stream()
                    .map(ReaderCommentWrapper::wrap)
                    .toList();
        } catch (WebloggerException | RuntimeException e) {
            log.error("Could not load the comments of entry {}", this.pojo.getId(), e);
            return List.of();
        }
    }

    public JsonLdType getJsonLdType() {
        return this.pojo.getJsonLdType();
    }

    public Double getGeoLatitude() {
        return this.pojo.getGeoLatitude();
    }

    public Double getGeoLongitude() {
        return this.pojo.getGeoLongitude();
    }

    public Timestamp getEventStart() {
        return this.pojo.getEventStart();
    }

    public Timestamp getEventEnd() {
        return this.pojo.getEventEnd();
    }

    public String getEventLocation() {
        return HTMLSanitizer.conditionallyToPlainText(this.pojo.getEventLocation());
    }

    private MediaFileWrapper resolveMediaFile(String mediaFileId) {
        if (mediaFileId == null) {
            return null;
        }
        try {
            MediaFile mediaFile = weblogger.getMediaFileManager().getMediaFile(mediaFileId);
            return MediaFileWrapper.wrap(mediaFile, urlStrategy, weblogger);
        } catch (Exception e) {
            log.debug("Could not resolve media file {}", mediaFileId, e);
            return null;
        }
    }

    /**
     * this is a special method to access the original pojo.
     * we don't really want to do this, but it's necessary
     * because some parts of the rendering process still need the
     * orginal pojo object.
     */
    public WeblogEntry getPojo() {
        return this.pojo;
    }
    
}
