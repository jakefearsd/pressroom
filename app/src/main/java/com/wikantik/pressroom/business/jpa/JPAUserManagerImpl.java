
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

import java.sql.Timestamp;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.Weblogger;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.PressroomPermission;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.UserRole;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;


/**
 * JPA implementation of {@link UserManager}: accounts (authors, readers and
 * agents), their roles and their per-weblog permissions.
 *
 * <p>Roles and permissions are rows keyed by user name, with no foreign key
 * to the account, so {@link #removeUser} must delete them itself or the next
 * account given that name inherits the authority. Grants are
 * {@code INSERT ... ON CONFLICT DO NOTHING}, safe to repeat. Only
 * {@link #addUser} grants the author roles; {@link #addReader} grants just
 * {@code reader}, and {@link #addAgent} refuses an account with a password.
 *
 * <p>A bean built by {@code WebloggerBeanConfig}; it reaches the comment
 * manager through the {@code Weblogger} it is handed.
 */
public class JPAUserManagerImpl implements UserManager {
    private static final Logger log = LoggerFactory.getLogger(JPAUserManagerImpl.class);

    /** A role, unless the user already holds it; see {@link #grantRole}. */
    private static final String INSERT_ROLE =
            "INSERT INTO userrole (id, username, rolename) VALUES (?1, ?2, ?3) "
            + "ON CONFLICT (username, rolename) DO NOTHING";

    /** A weblog permission, unless the user already has one there; see {@link #grantWeblogPermission}. */
    private static final String INSERT_PERMISSION =
            "INSERT INTO pressroom_permission (id, username, actions, objectid, objecttype, datecreated) "
            + "VALUES (?1, ?2, ?3, ?4, 'Weblog', ?5) "
            + "ON CONFLICT (username, objectid, objecttype) DO NOTHING";

    /**
     * Holds an account while something is granted to it by name, which no foreign key does: a removal
     * waits for the grant and takes it along, and a grant that comes later finds nobody.
     */
    private static final String HOLD = "SELECT id FROM pressroom_user WHERE id = ?1 FOR KEY SHARE";

    /** Holds an account about to be removed against such a grant. */
    private static final String HOLD_ALONE = "SELECT id FROM pressroom_user WHERE id = ?1 FOR UPDATE";

    private final Weblogger pressroom;
    private final JPAPersistenceStrategy strategy;
    private final SsoIdentityStore identities;
    
    // cached mapping of userNames -> userIds
    // NOTE: if we ever allow changing usernames, evict the old one
    private final IdLookupCache<String, User> userByName = new IdLookupCache<>(
            this::getUser, User::getUserName, User::getId);
    

    public JPAUserManagerImpl(Weblogger pressroom, JPAPersistenceStrategy strat) {
        log.debug("Instantiating JPA User Manager");
        this.pressroom = pressroom;
        this.strategy = strat;
        this.identities = new SsoIdentityStore(strat);
    }


    @Override
    public void release() {}
    
    
    //--------------------------------------------------------------- user CRUD
 
    @Override
    public void saveUser(User user) throws WebloggerException {
        this.strategy.store(user);
    }

    
    @Override
    public void removeUser(User user) throws WebloggerException {
        String userName = user.getUserName();
        // First, so that the roles and permissions read below are all there will be.
        held(HOLD_ALONE, user);

        // remove permissions, maintaining both sides of relationship
        List<WeblogPermission> perms = getWeblogPermissions(user);
        for (WeblogPermission perm : perms) {
            this.strategy.remove(perm);
        }

        // pressroom_user_token rows FK the user with no cascade
        Query removeTokens = strategy.getNamedUpdate("UserToken.removeByUser");
        removeTokens.setParameter(1, user);
        removeTokens.executeUpdate();

        // pressroom_api_token rows FK the user with no cascade, same reason
        Query removeApiTokens = strategy.getNamedUpdate("ApiToken.removeByUser");
        removeApiTokens.setParameter(1, user);
        removeApiTokens.executeUpdate();

        // userrole rows are keyed by username with no foreign key: left behind,
        // they would hand this account's authority to the next account given
        // the same name
        TypedQuery<UserRole> roles = strategy.getNamedQuery("UserRole.getByUserName", UserRole.class);
        roles.setParameter(1, userName);
        for (UserRole role : roles.getResultList()) {
            this.strategy.remove(role);
        }

        // reader comments by the user, and the owners' replies to them; the
        // database would cascade, but not the shared cache
        pressroom.getCommentManager().removeCommentsByAuthor(user);

        this.strategy.remove(user);

        // remove entry from cache mapping
        this.userByName.evict(userName);
    }

    
    @Override
    public void addUser(User newUser) throws WebloggerException {

        if (newUser == null) {
            throw new WebloggerException("cannot add null user");
        }
        
        boolean adminUser = false;
        List<User> existingUsers = this.getUsers(Boolean.TRUE, null, null, 0, 1);
        boolean firstUserAdmin = WebloggerConfig.getBooleanProperty("users.firstUserAdmin");
        if (existingUsers.isEmpty() && firstUserAdmin) {
            // Make first user an admin
            adminUser = true;

            newUser.setEnabled(Boolean.TRUE);
        }

        // Any account, enabled or not, as addAgent and addReader ask: a
        // disabled account still holds its name in the table.
        if (getUserByUserName(newUser.getUserName(), null) != null
                || getUserByUserName(newUser.getUserName().toLowerCase(Locale.ROOT), null) != null) {
            throw new WebloggerException("error.add.user.userNameInUse");
        }

        this.strategy.store(newUser);

        grantRole("editor", newUser);
        if (adminUser) {
            grantRole("admin", newUser);
        }
    }

    @Override
    public User getUser(String id) throws WebloggerException {
        return this.strategy.load(User.class, id);
    }

    //------------------------------------------------------------ user queries

    @Override
    public User getUserByUserName(String userName) throws WebloggerException {
        return getUserByUserName(userName, Boolean.TRUE);
    }



    @Override
    public User getUserByUserName(String userName, Boolean enabled)
            throws WebloggerException {

        if (userName==null) {
            throw new WebloggerException("userName cannot be null");
        }
        
        // Looked up by name alone and the enabled status checked here: the
        // name is unique, so this answers what the by-name-and-enabled query did.
        User user = userByName.find(userName, key -> {
            TypedQuery<User> query = strategy.getNamedQuery("User.getByUserName", User.class);
            query.setParameter(1, key);
            return query.getSingleResultOrNull();
        });
        return user != null && (enabled == null || enabled.equals(user.getEnabled())) ? user : null;
    }

    @Override
    public User getUserByEmail(String emailAddress) throws WebloggerException {
        if (emailAddress == null) {
            throw new WebloggerException("emailAddress cannot be null");
        }
        TypedQuery<User> query = strategy.getNamedQuery("User.getByEmailAddress&Enabled", User.class);
        query.setParameter(1, emailAddress);
        query.setParameter(2, Boolean.TRUE);
        query.setParameter(3, User.Kind.PERSON);
        // emailaddress has no unique constraint at the database level, so
        // more than one enabled account could share an address; the query is
        // ordered deterministically and this caps it to one so a duplicate
        // cannot throw NonUniqueResultException.
        query.setMaxResults(1);
        return query.getSingleResultOrNull();
    }

    @Override
    public User getUserBySsoIdentity(String issuer, String subject) throws WebloggerException {
        if (issuer == null || subject == null) {
            throw new WebloggerException("issuer and subject cannot be null");
        }
        String id = identities.findUserId(issuer, subject).orElse(null);
        if (id != null) {
            return getUser(id);
        }
        // An account a release before V070 made has the columns and no row. The
        // row is the sign-in's to write, once it has not refused the account.
        TypedQuery<User> query = strategy.getNamedQuery("User.getBySsoColumns", User.class);
        query.setParameter(1, issuer);
        query.setParameter(2, subject);
        return query.getSingleResultOrNull();
    }

    @Override
    public Optional<Long> ssoIdentityConnectedAt(User user, String issuer, String subject) throws WebloggerException {
        return identities.connectedAt(user.getId(), issuer, subject);
    }

    @Override
    public void addReader(User newUser) throws WebloggerException {
        if (newUser == null || !newUser.isSsoBound()) {
            throw new WebloggerException("addReader needs an account bound to an SSO identity");
        }
        // Deliberately NOT addUser: that grants "editor" to every new account and
        // "admin" to the first one when users.firstUserAdmin is set. A reader holds
        // exactly one role, whatever the table looks like (reader sign-in spec, criterion 15).
        if (getUserByUserName(newUser.getUserName(), null) != null) {
            throw new WebloggerException("error.add.user.userNameInUse");
        }
        this.strategy.store(newUser);
        grantRole("reader", newUser);
        identities.add(newUser.getId(), newUser.getSsoIssuer(), newUser.getSsoSubject());
    }

    @Override
    public void addAgent(User agent, boolean siteAdmin) throws WebloggerException {
        if (agent == null || agent.getUserName() == null) {
            throw new WebloggerException("cannot add an agent without a username");
        }
        if (agent.getPassword() != null) {
            // Spec 2026-10-13: an agent never signs in. A password would be a
            // second credential nobody can see or revoke from the agent page.
            throw new WebloggerException("an agent account has no password");
        }
        if (getUserByUserName(agent.getUserName(), null) != null
                || getUserByUserName(agent.getUserName().toLowerCase(Locale.ROOT), null) != null) {
            throw new WebloggerException("error.add.user.userNameInUse");
        }
        agent.setKind(User.Kind.AGENT);
        agent.setEnabled(Boolean.TRUE);
        if (StringUtils.isBlank(agent.getEmailAddress())) {
            agent.setEmailAddress(agent.getUserName() + "@" + User.AGENT_EMAIL_DOMAIN);
        }
        if (agent.getDateCreated() == null) {
            agent.setDateCreated(new Date());
        }
        this.strategy.store(agent);
        grantRole("editor", agent);
        if (siteAdmin) {
            grantRole("admin", agent);
        }
    }

    @Override
    public void recordLogin(String userName) throws WebloggerException {
        User user = getUserByUserName(userName, null);
        if (user != null) {
            user.setLastLogin(new Date());
            this.strategy.store(user);
        }
    }

    @Override
    public List<User> getAccounts(User.Kind kind, String text) throws WebloggerException {
        TypedQuery<User> query;
        if (kind == null) {
            query = strategy.getNamedQuery("User.getAllOrderByUserName", User.class);
        } else {
            query = strategy.getNamedQuery("User.getByKindOrderByUserName", User.class);
            query.setParameter(1, kind);
        }
        List<User> accounts = query.getResultList();
        String needle = StringUtils.trimToNull(text);
        if (needle == null) {
            return accounts;
        }
        // Filtered here rather than in JPQL: a LIKE pattern would turn a
        // typed % or _ into a wildcard, and the list is a few dozen rows.
        return accounts.stream().filter(user -> mentions(user, needle)).toList();
    }

    private static boolean mentions(User user, String needle) {
        return Strings.CI.contains(user.getUserName(), needle)
                || Strings.CI.contains(user.getScreenName(), needle)
                || Strings.CI.contains(user.getFullName(), needle)
                || Strings.CI.contains(user.getEmailAddress(), needle);
    }


    @Override
    public List<User> getUsers(Boolean enabled, Date startDate, Date endDate,
            int offset, int length)
            throws WebloggerException {

        // Each filter is applied only when given: a null date is no bound at
        // all, as UserManager documents. This used to default a null endDate
        // to "now" with a strict "<", which hid any account stamped in the
        // same millisecond as the listing -- and every caller passes null.
        List<String> predicates = new ArrayList<>();
        JpqlParameters params = new JpqlParameters();
        if (enabled != null) {
            predicates.add("u.enabled = " + params.bind(enabled));
        }
        if (endDate != null) {
            predicates.add("u.dateCreated < " + params.bind(new Timestamp(endDate.getTime())));
        }
        if (startDate != null) {
            predicates.add("u.dateCreated > " + params.bind(new Timestamp(startDate.getTime())));
        }
        String where = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);

        // The id tiebreak keeps same-timestamp accounts in one defined order,
        // or adjacent pages can repeat or skip a row.
        TypedQuery<User> query = strategy.getDynamicQuery(
                "SELECT u FROM User u" + where + " ORDER BY u.dateCreated DESC, u.id", User.class);
        params.setOn(query);
        JpqlParameters.page(query, offset, length);
        return query.getResultList();
    }

    @Override
    public List<User> getUsersStartingWith(String startsWith, Boolean enabled,
            int offset, int length) throws WebloggerException {
        TypedQuery<User> query;

        if (enabled != null) {
            if (startsWith != null) {
                query = strategy.getNamedQuery(
                        "User.getByEnabled&UserNameOrEmailAddressStartsWith", User.class);
                query.setParameter(1, enabled);
                query.setParameter(2, startsWith + '%');
                query.setParameter(3, startsWith + '%');
            } else {
                query = strategy.getNamedQuery(
                        "User.getByEnabled", User.class);
                query.setParameter(1, enabled);
            }
        } else {
            if (startsWith != null) {
                query = strategy.getNamedQuery(
                        "User.getByUserNameOrEmailAddressStartsWith", User.class);
                query.setParameter(1, startsWith +  '%');
            } else {
                query = strategy.getNamedQuery("User.getAll", User.class);
            }
        }
        JpqlParameters.page(query, offset, length);
        return query.getResultList();
    }

    
    @Override
    public Map<String, Long> getUserNameLetterMap() throws WebloggerException {
        return LetterIndex.counts(strategy.getNamedQuery("User.getCountByUserNameLike", Long.class));
    }

    
    @Override
    public List<User> getUsersByLetter(char letter, int offset, int length)
            throws WebloggerException {
        TypedQuery<User> query = strategy.getNamedQuery(
                "User.getByUserNameOrderByUserName", User.class);
        query.setParameter(1, LetterIndex.pattern(letter));
        JpqlParameters.page(query, offset, length);
        return query.getResultList();
    }

    
    /**
     * Get count of users, enabled only
     */
    @Override
    public long getUserCount() throws WebloggerException {
        TypedQuery<Long> q = strategy.getNamedQuery("User.getCountEnabledDistinct", Long.class);
        q.setParameter(1, Boolean.TRUE);
        List<Long> results = q.getResultList();
        return results.get(0);
    }

    //-------------------------------------------------------- permissions CRUD
 
    @Override
    public boolean checkPermission(PressroomPermission perm, User user) throws WebloggerException {

        // if permission a weblog permission
        if (perm instanceof WeblogPermission permToCheck) {
            // if user has specified permission in weblog return true
            try {
                PressroomPermission existingPerm = getWeblogPermission(permToCheck.getObjectId(), user);
                if (existingPerm != null && existingPerm.implies(perm)) {
                    return true;
                }
            } catch (WebloggerException ignored) {
            }
        }

        // if Blog Server admin would still have weblog permission above
        GlobalPermission globalPerm = globalPermissionOf(user);
        if (globalPerm.implies(perm)) {
            return true;
        }

        log.debug("PERM CHECK FAILED: user {} does not have {}", user.getUserName(), perm.toString());
        return false;
    }

    
    @Override
    public WeblogPermission getWeblogPermission(Weblog weblog, User user) throws WebloggerException {
        return getWeblogPermission(weblog.getHandle(), user);
    }

    /**
     * The permission row for a user on the weblog named by {@code handle} --
     * what a {@code WeblogPermission}'s {@code objectId} is. {@code checkPermission}
     * uses this form so it never has to resolve the weblog entity just to
     * look the row up again by its handle.
     */
    private WeblogPermission getWeblogPermission(String handle, User user) throws WebloggerException {
        TypedQuery<WeblogPermission> q = strategy.getNamedQuery("WeblogPermission.getByUserName&WeblogId"
                , WeblogPermission.class);
        q.setParameter(1, user.getUserName());
        q.setParameter(2, handle);
        return q.getSingleResultOrNull();
    }

    /**
     * The global permission a user's roles imply. This used to be the
     * {@code GlobalPermission(User)} constructor, which asked this manager for
     * the roles through the static service locator; resolving the roles is
     * this manager's job, the role-to-action mapping stays on the permission.
     */
    public GlobalPermission globalPermissionOf(User user) throws WebloggerException {
        return GlobalPermission.impliedByRoles(user, getRoles(user));
    }

    /**
     * Adds {@code actions} to the user's permission on the weblog, creating
     * it if there is none. A new permission is inserted at once with {@code
     * ON CONFLICT DO NOTHING} on {@code perm_username_object_uq} (V045), not
     * persisted for the commit: checking first and inserting at commit let
     * two overlapping grants (a double-submitted form) both store a row, and
     * every later lookup then failed on the pair. A grant that meets a row
     * another transaction is inserting waits for it to commit, and then adds
     * its actions to that row instead. One this transaction inserted earlier
     * is found by the lookup, the insert having been written at once.
     *
     * @throws WebloggerException also when the account no longer exists
     */
    @Override
    public void grantWeblogPermission(Weblog weblog, User user, List<String> actions) throws WebloggerException {
        requireStored(user);
        WeblogPermission existingPerm = getWeblogPermission(weblog.getHandle(), user);
        if (existingPerm == null) {
            WeblogPermission perm = new WeblogPermission(weblog, user, actions);
            int inserted = insertNow(strategy.getNativeQuery(INSERT_PERMISSION)
                    .setParameter(1, perm.getId())
                    .setParameter(2, perm.getUserName())
                    .setParameter(3, perm.getActions())
                    .setParameter(4, perm.getObjectId())
                    .setParameter(5, new Timestamp(perm.getDateCreated().getTime())));
            if (inserted == 1) {
                return;
            }
            existingPerm = getWeblogPermission(weblog.getHandle(), user);
            if (existingPerm == null) {
                throw new WebloggerException("Permission of " + user.getUserName() + " on "
                        + weblog.getHandle() + " neither inserted nor found");
            }
        }
        existingPerm.addActions(actions);
        this.strategy.store(existingPerm);
    }


    @Override
    public void revokeWeblogPermission(Weblog weblog, User user, List<String> actions) throws WebloggerException {

        // get specified permission
        TypedQuery<WeblogPermission> q = strategy.getNamedQuery("WeblogPermission.getByUserName&WeblogId",
                WeblogPermission.class);
        q.setParameter(1, user.getUserName());
        q.setParameter(2, weblog.getHandle());
        WeblogPermission oldperm = q.getSingleResultOrNull();
        if (oldperm == null) {
            throw new WebloggerException("ERROR: permission not found");
        }

        // remove actions specified in perm argument
        oldperm.removeActions(actions);

        if (oldperm.isEmpty()) {
            // no actions left in permission so remove it
            this.strategy.remove(oldperm);
        } else {
            // otherwise save it
            this.strategy.store(oldperm);
        }
    }

    
    @Override
    public List<WeblogPermission> getWeblogPermissions(User user) throws WebloggerException {
        TypedQuery<WeblogPermission> q = strategy.getNamedQuery("WeblogPermission.getByUserName",
                WeblogPermission.class);
        q.setParameter(1, user.getUserName());
        return q.getResultList();
    }

    @Override
    public List<WeblogPermission> getWeblogPermissions(Weblog weblog) throws WebloggerException {
        TypedQuery<WeblogPermission> q = strategy.getNamedQuery("WeblogPermission.getByWeblogId",
                WeblogPermission.class);
        q.setParameter(1, weblog.getHandle());
        return q.getResultList();
    }

    @Override
    public Map<String, List<WeblogPermission>> getMembershipsByUserName() throws WebloggerException {
        return strategy.getNamedQuery("WeblogPermission.getAll", WeblogPermission.class).getResultList().stream()
                .collect(Collectors.groupingBy(WeblogPermission::getUserName));
    }

    @Override
    public Map<String, List<String>> getRolesByUserName() throws WebloggerException {
        return strategy.getNamedQuery("UserRole.getAll", UserRole.class).getResultList().stream()
                .collect(Collectors.groupingBy(UserRole::getUserName,
                        Collectors.mapping(UserRole::getRole, Collectors.toList())));
    }

    @Override
    public List<String> getScreenNamesOfWeblogMembers() throws WebloggerException {
        return strategy.getNamedQuery("User.getScreenNamesOfWeblogMembers", String.class).getResultList();
    }

//-------------------------------------------------------------- role CRUD
 
    
    /**
     * Returns true if user has role specified.
     */
    @Override
    public boolean hasRole(String roleName, User user) throws WebloggerException {
        TypedQuery<UserRole> q = strategy.getNamedQuery("UserRole.getByUserNameAndRole", UserRole.class);
        q.setParameter(1, user.getUserName());
        q.setParameter(2, roleName);
        return q.getSingleResultOrNull() != null;
    }

    
    /**
     * Get all of user's roles.
     */
    @Override
    public List<String> getRoles(User user) throws WebloggerException {
        TypedQuery<UserRole> q = strategy.getNamedQuery("UserRole.getByUserName", UserRole.class);
        q.setParameter(1, user.getUserName());
        List<UserRole> roles = q.getResultList();
        List<String> roleNames = new ArrayList<>();
        if (roles != null) {
            for (UserRole userRole : roles) {
                roleNames.add(userRole.getRole());
            }
        }
        return roleNames;
    }

    /**
     * Grant to user role specified by role name.
     *
     * @throws WebloggerException also when the account no longer exists
     */
    @Override
    public void grantRole(String roleName, User user) throws WebloggerException {
        // Inserted at once, ON CONFLICT DO NOTHING on ur_username_rolename_uq
        // (V045): a role already held -- committed, inserted earlier in this
        // transaction, or being inserted by an overlapping one, which this
        // waits for -- is simply held. Checking first and persisting for the
        // commit stored a second row whenever two grants overlapped, or one
        // transaction granted the same role twice (the check cannot see an
        // unwritten insert). The statement writes this transaction's pending
        // changes first, so a role revoked earlier in it is gone by then and
        // is granted again rather than skipped.
        requireStored(user);
        insertNow(strategy.getNativeQuery(INSERT_ROLE)
                .setParameter(1, new UserRole(user.getUserName(), roleName).getId())
                .setParameter(2, user.getUserName())
                .setParameter(3, roleName));
    }

    private void requireStored(User user) throws WebloggerException {
        if (!held(HOLD, user)) {
            throw new WebloggerException("the account no longer exists");
        }
    }

    /** Locks the account's row until the unit of work ends, after writing what is pending; false when it has none. */
    private boolean held(String lock, User user) throws WebloggerException {
        try {
            return !strategy.getNativeQuery(lock).setParameter(1, user.getId()).getResultList().isEmpty();
        } catch (PersistenceException e) {
            throw new WebloggerException(e);
        }
    }

    /**
     * Runs a grant's insert, which first writes the transaction's pending
     * changes. A failure among those (a concurrent first sign-in's duplicate
     * reader, say) is reported as {@link WebloggerException}, as the commit
     * would have reported it: callers such as ReaderAccounts decide a race on
     * that exception, and an unchecked PersistenceException escaped them.
     */
    private static int insertNow(Query insert) throws WebloggerException {
        try {
            return insert.executeUpdate();
        } catch (PersistenceException e) {
            throw new WebloggerException(e);
        }
    }

    
    @Override
    public void revokeRole(String roleName, User user) throws WebloggerException {
        TypedQuery<UserRole> q = strategy.getNamedQuery("UserRole.getByUserNameAndRole", UserRole.class);
        q.setParameter(1, user.getUserName());
        q.setParameter(2, roleName);
        UserRole role = q.getSingleResultOrNull();
        if (role == null) {
            throw new WebloggerException("Cannot revoke role " + roleName + ": user " + user.getUserName()
                    + " does not have it");
        }
        this.strategy.remove(role);
    }
}
