package com.wikantik.pressroom.business.sso;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.CommentManager;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.reader.ReaderStateService;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import jakarta.persistence.PersistenceException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Makes one account of two that are the same person's: a reader account, made by a public sign-in, goes
 * into the account they write with. Its comments, saves, follows, history and identities move, what both
 * have is kept once, and the reader account is removed. The settings are the main account's: it keeps
 * history only if it did, but a reader who wanted no reply mail gets none here either.
 *
 * <p>Only an account that has done nothing but read and comment is merged. One that ever wrote, or holds
 * any right or credential, is refused: those are kept by username or belong to someone's work, and moving
 * them is not this class's to decide. {@code ReaderMergeTest} lists every column that names an account
 * and what happens to it.
 */
@Component
public class ReaderMerge {

    private static final String READER = "reader";

    /** Work that names its author by username, which no foreign key would hold on to. */
    private static final String HAS_WRITTEN = """
            SELECT u.id FROM pressroom_user u WHERE u.id = ?1 AND (
                EXISTS (SELECT 1 FROM weblogentry x WHERE x.creator = u.username)
                OR EXISTS (SELECT 1 FROM weblogentry_revision x WHERE x.creator = u.username)
                OR EXISTS (SELECT 1 FROM pressroom_weblogentrytag x WHERE x.creator = u.username)
                OR EXISTS (SELECT 1 FROM pressroom_weblogpage_revision x WHERE x.creator = u.username)
                OR EXISTS (SELECT 1 FROM pressroom_mediafile x WHERE x.creator = u.username)
                OR EXISTS (SELECT 1 FROM weblog x WHERE x.creator = u.username))""";

    private static final String HAS_TOKENS = """
            SELECT u.id FROM pressroom_user u WHERE u.id = ?1
                AND EXISTS (SELECT 1 FROM pressroom_api_token x WHERE x.userid = u.id OR x.issued_by = u.id)""";

    private final Weblogger weblogger;
    private final Supplier<JPAPersistenceStrategy> strategy;
    private final SsoIdentityStore identities;
    private final ReaderStateService readers;

    /**
     * @param weblogger  the lazily-resolved business tier
     * @param strategy   resolved on first use: the business tier is built lazily, after this bean
     * @param identities which account holds each provider identity
     * @param readers    saves, follows and history
     */
    @Autowired
    public ReaderMerge(@Lazy Weblogger weblogger, ObjectProvider<JPAPersistenceStrategy> strategy,
            SsoIdentityStore identities, ReaderStateService readers) {
        this(weblogger, strategy::getObject, identities, readers);
    }

    ReaderMerge(Weblogger weblogger, Supplier<JPAPersistenceStrategy> strategy, SsoIdentityStore identities,
            ReaderStateService readers) {
        this.weblogger = weblogger;
        this.strategy = strategy;
        this.identities = identities;
        this.readers = readers;
    }

    /**
     * Merges {@code reader} into {@code target}, in the caller's transaction. The caller commits, or
     * releases on any exception, and nothing has then changed. Both accounts stay locked until it does.
     *
     * @param reader managed; the account that goes
     * @param target managed; the account that stays
     * @return the weblogs whose pages show a moved comment, to expire once this is committed
     * @throws MergeRefused when {@code reader} is more than a reader's account; nothing was written
     */
    public List<Weblog> merge(User reader, User target) throws MergeRefused, WebloggerException {
        identities.lockAccounts(reader, target);
        requireOnlyAReader(reader);
        CommentManager comments = weblogger.getCommentManager();
        List<Weblog> shown = comments.getWeblogsWithPublishedCommentsBy(reader);
        comments.reassignComments(reader, target);
        readers.moveAll(reader, target);
        identities.moveAll(reader.getId(), target.getId());
        // The columns' pair goes with the account. One a release before V070 made has no row to move.
        identities.add(target.getId(), reader.getSsoIssuer(), reader.getSsoSubject());
        UserManager users = weblogger.getUserManager();
        if (!reader.isNotifyReplies() && target.isNotifyReplies()) {
            target.setNotifyReplies(false);
            users.saveUser(target);
        }
        users.removeUser(reader);
        return shown;
    }

    private void requireOnlyAReader(User account) throws MergeRefused, WebloggerException {
        if (account.isAgent() || !account.isSsoBound() || !User.SSO_PASSWORD_MARKER.equals(account.getPassword())) {
            throw new MergeRefused("the other account has a password");
        }
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw new MergeRefused("the other account is disabled");
        }
        UserManager users = weblogger.getUserManager();
        if (!Set.of(READER).containsAll(users.getRoles(account))) {
            throw new MergeRefused("the other account holds a role");
        }
        if (!users.getWeblogPermissions(account).isEmpty()) {
            throw new MergeRefused("the other account is a weblog's member");
        }
        if (matches(HAS_WRITTEN, account)) {
            throw new MergeRefused("the other account has written");
        }
        if (matches(HAS_TOKENS, account)) {
            throw new MergeRefused("the other account has API tokens");
        }
    }

    private boolean matches(String sql, User account) throws WebloggerException {
        try {
            return !strategy.get().getNativeQuery(sql).setParameter(1, account.getId()).getResultList().isEmpty();
        } catch (PersistenceException e) {
            throw new WebloggerException("what an account has written could not be read", e);
        }
    }
}
