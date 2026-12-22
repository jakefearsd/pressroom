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
package com.wikantik.pressroom.business.jpa;

import java.util.LinkedHashSet;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import jakarta.persistence.TypedQuery;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.CommentManager;
import com.wikantik.pressroom.pojos.ReaderComment;
import com.wikantik.pressroom.pojos.ReaderComment.Status;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * JPA implementation of {@link CommentManager}.
 */
public class JPACommentManagerImpl implements CommentManager {

    private static final Logger log =
            LoggerFactory.getLogger(JPACommentManagerImpl.class);

    private final JPAPersistenceStrategy strategy;

    protected JPACommentManagerImpl(JPAPersistenceStrategy strategy) {
        log.debug("Instantiating JPA Comment Manager");
        this.strategy = strategy;
    }

    @Override
    public void saveComment(ReaderComment c) throws WebloggerException {
        strategy.store(c);
        // Keep the inverse side coherent: the shared cache may hold the parent
        // without its reply, and nothing else would tell it.
        if (c.getReplyTo() != null) {
            c.getReplyTo().setReply(c);
        }
    }

    @Override
    public void removeComment(ReaderComment c) throws WebloggerException {
        if (c.getReplyTo() != null) {
            c.getReplyTo().setReply(null);
        }
        ReaderComment reply = c.getReply();
        if (reply != null) {
            c.setReply(null);
            strategy.remove(reply);
        }
        strategy.remove(c);
    }

    @Override
    public void removeCommentsForEntry(WeblogEntry entry) throws WebloggerException {
        TypedQuery<ReaderComment> query = strategy.getNamedQuery("ReaderComment.getByEntry", ReaderComment.class);
        query.setParameter(1, entry);
        removeAll(new LinkedHashSet<>(query.getResultList()));
    }

    @Override
    public void removeCommentsByAuthor(User author) throws WebloggerException {
        Set<ReaderComment> doomed = new LinkedHashSet<>();
        for (ReaderComment c : getCommentsByAuthor(author)) {
            doomed.add(c);
            if (c.getReply() != null) {
                doomed.add(c.getReply());
            }
        }
        removeAll(doomed);
    }

    @Override
    public void reassignComments(User from, User to) throws WebloggerException {
        // A bulk update, not setAuthor on each: it reaches a comment committed since the list was read,
        // and EclipseLink drops the class from the shared cache when it commits.
        strategy.getNamedUpdate("ReaderComment.reassign").setParameter(1, from).setParameter(2, to).executeUpdate();
    }

    /** Replies first, each unhooked from its parent, so no cached parent keeps pointing at a removed row. */
    private void removeAll(Set<ReaderComment> doomed) throws WebloggerException {
        for (ReaderComment c : doomed) {
            if (c.getReplyTo() != null) {
                removeComment(c);
            }
        }
        for (ReaderComment c : doomed) {
            if (c.getReplyTo() == null) {
                removeComment(c);
            }
        }
    }

    @Override
    public ReaderComment getComment(String id) throws WebloggerException {
        if (id == null) {
            return null;
        }
        return strategy.load(ReaderComment.class, id);
    }

    @Override
    // Unpaged on purpose: the entry page renders the whole thread, and the per-account rate limit
    // plus moderation keep a thread small. If threads ever grow to thousands, paging starts here.
    public List<ReaderComment> getPublishedForEntry(WeblogEntry entry) throws WebloggerException {
        TypedQuery<ReaderComment> query = strategy.getNamedQuery(
                "ReaderComment.getPublishedForEntry", ReaderComment.class);
        query.setParameter(1, entry);
        return query.getResultList();
    }

    @Override
    public List<ReaderComment> getComments(Weblog weblog, Status status, WeblogEntry entry,
            int offset, int length) throws WebloggerException {
        return getComments(weblog, status, entry, false, offset, length);
    }

    @Override
    public List<ReaderComment> getComments(Weblog weblog, Status status, WeblogEntry entry, boolean topLevelOnly,
            int offset, int length) throws WebloggerException {
        return list(new Criteria(List.of(weblog), status, entry, topLevelOnly), offset, length);
    }

    @Override
    public List<ReaderComment> getComments(Collection<Weblog> weblogs, Status status, int offset, int length)
            throws WebloggerException {
        return list(new Criteria(weblogs, status, null, false), offset, length);
    }

    @Override
    public long countComments(Collection<Weblog> weblogs, Status status) throws WebloggerException {
        return count(new Criteria(weblogs, status, null, false));
    }

    @Override
    public long countComments(Weblog weblog, Status status) throws WebloggerException {
        return countComments(weblog, status, null);
    }

    @Override
    public long countComments(Weblog weblog, Status status, WeblogEntry entry) throws WebloggerException {
        return countComments(weblog, status, entry, false);
    }

    @Override
    public long countComments(Weblog weblog, Status status, WeblogEntry entry, boolean topLevelOnly)
            throws WebloggerException {
        return count(new Criteria(List.of(weblog), status, entry, topLevelOnly));
    }

    @Override
    public long countForEntry(WeblogEntry entry, Status status) throws WebloggerException {
        JpqlParameters params = new JpqlParameters();
        StringBuilder jpql = new StringBuilder(
                "SELECT COUNT(c) FROM ReaderComment c WHERE c.replyTo IS NULL AND c.entry = ").append(params.bind(entry));
        params.andIf(jpql, " AND c.status = ", status);
        TypedQuery<Long> query = strategy.getDynamicQuery(jpql.toString(), Long.class);
        params.setOn(query);
        return query.getSingleResult();
    }

    /**
     * Which comments a listing or a count is about.
     *
     * @param weblogs on the entries of any of these; with none, no comment matches
     * @param status only these, or null for any
     * @param entry only on this entry, or null for any
     * @param topLevelOnly leave out the replies
     */
    private record Criteria(Collection<Weblog> weblogs, Status status, WeblogEntry entry, boolean topLevelOnly) {

        boolean matchesNothing() {
            return weblogs.isEmpty();
        }

        /** The query for these comments, from {@code select} to its last condition. */
        StringBuilder toJpql(String select, JpqlParameters params) {
            StringBuilder jpql = new StringBuilder(select)
                    .append(" FROM ReaderComment c WHERE c.entry.website IN (").append(params.bindAll(weblogs)).append(')');
            params.andIf(jpql, " AND c.status = ", status);
            params.andIf(jpql, " AND c.entry = ", entry);
            if (topLevelOnly) {
                jpql.append(" AND c.replyTo IS NULL");
            }
            return jpql;
        }
    }

    /** The newest first; the id keeps comments made in the same instant in one order from page to page. */
    private List<ReaderComment> list(Criteria criteria, int offset, int length) throws WebloggerException {
        if (criteria.matchesNothing()) {
            return List.of();
        }
        JpqlParameters params = new JpqlParameters();
        String jpql = criteria.toJpql("SELECT c", params).append(" ORDER BY c.created DESC, c.id").toString();
        TypedQuery<ReaderComment> query = strategy.getDynamicQuery(jpql, ReaderComment.class);
        params.setOn(query);
        query.setFirstResult(offset);
        query.setMaxResults(length);
        return query.getResultList();
    }

    private long count(Criteria criteria) throws WebloggerException {
        if (criteria.matchesNothing()) {
            return 0;
        }
        JpqlParameters params = new JpqlParameters();
        TypedQuery<Long> query = strategy.getDynamicQuery(
                criteria.toJpql("SELECT COUNT(c)", params).toString(), Long.class);
        params.setOn(query);
        return query.getSingleResult();
    }

    @Override
    public List<ReaderComment> getPendingForEntryAndAuthor(WeblogEntry entry, User author)
            throws WebloggerException {
        TypedQuery<ReaderComment> query = strategy.getNamedQuery(
                "ReaderComment.getPendingForEntryAndAuthor", ReaderComment.class);
        query.setParameter(1, entry);
        query.setParameter(2, author);
        return query.getResultList();
    }

    @Override
    public List<String> getPublishedIdsForEntryAndAuthor(WeblogEntry entry, User author)
            throws WebloggerException {
        TypedQuery<String> query = strategy.getNamedQuery(
                "ReaderComment.getPublishedIdsForEntryAndAuthor", String.class);
        query.setParameter(1, entry);
        query.setParameter(2, author);
        return query.getResultList();
    }

    @Override
    public List<ReaderComment> getCommentsByAuthor(User author) throws WebloggerException {
        TypedQuery<ReaderComment> query = strategy.getNamedQuery(
                "ReaderComment.getByAuthor", ReaderComment.class);
        query.setParameter(1, author);
        return query.getResultList();
    }

    @Override
    public boolean isTrusted(User author, Weblog weblog) throws WebloggerException {
        return countByStatus(author, weblog, Status.PUBLISHED) > 0
                && countByStatus(author, weblog, Status.HIDDEN) == 0;
    }

    @Override
    public boolean isTrustedAsReader(User author, Weblog weblog) throws WebloggerException {
        TypedQuery<Long> query = strategy.getNamedQuery(
                "ReaderComment.countPublishedAsReader", Long.class);
        query.setParameter(1, author);
        query.setParameter(2, weblog);
        return query.getSingleResult() > 0
                && countByStatus(author, weblog, Status.HIDDEN) == 0;
    }

    private long countByStatus(User author, Weblog weblog, Status status) throws WebloggerException {
        TypedQuery<Long> query = strategy.getNamedQuery(
                "ReaderComment.countByAuthorWeblogStatus", Long.class);
        query.setParameter(1, author);
        query.setParameter(2, weblog);
        query.setParameter(3, status);
        return query.getSingleResult();
    }

    @Override
    public List<Weblog> getWeblogsWithPublishedCommentsBy(User author) throws WebloggerException {
        TypedQuery<Weblog> query = strategy.getNamedQuery(
                "ReaderComment.getWeblogsPublishedBy", Weblog.class);
        query.setParameter(1, author);
        return query.getResultList();
    }
}
