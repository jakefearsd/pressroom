package com.wikantik.pressroom.business.sso;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.User;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DB-backed: the rows of {@code pressroom_sso_identity}. */
class SsoIdentityStoreTest {

    private static final String ISSUER = "https://issuer.test";
    private static final String OTHER = "https://other.test";

    private final List<String> created = new ArrayList<>();
    private SsoIdentityStore store;
    private User ada;
    private User bob;
    private String sub;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        store = new SsoIdentityStore(TestUtils.persistenceStrategy());
        ada = account("ssoada");
        bob = account("ssobob");
        TestUtils.endSession(true);
        sub = "sub-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        for (String name : created) {
            TestUtils.teardownUser(name);
        }
        TestUtils.endSession(true);
    }

    @Test
    void anAccountHoldsSeveralIdentities() throws Exception {
        store.add(ada.getId(), ISSUER, sub);
        store.add(ada.getId(), OTHER, sub);
        TestUtils.endSession(true);

        assertEquals(Optional.of(ada.getId()), store.findUserId(ISSUER, sub));
        assertEquals(List.of(new SsoIdentity(ISSUER, sub), new SsoIdentity(OTHER, sub)), store.of(ada.getId()));
        assertEquals(Optional.empty(), store.findUserId(ISSUER, sub + "-nobody"));
        assertEquals(List.of(), store.of(bob.getId()));
    }

    /** What the accounts screen reads: every account's providers in one query, never a subject. */
    @Test
    void theIssuersOfEveryAccountComeInOneRead() throws Exception {
        store.add(ada.getId(), ISSUER, sub);
        store.add(ada.getId(), ISSUER, sub + "-2");
        store.add(ada.getId(), OTHER, sub);
        TestUtils.endSession(true);

        Map<String, Set<String>> all = store.issuersByAccount();

        assertEquals(Set.of(ISSUER, OTHER), all.get(ada.getId()));
        assertNull(all.get(bob.getId()));
    }

    @Test
    void addingAHeldRowAgainIsANoOpAndAnothersIsRefused() throws Exception {
        store.add(ada.getId(), ISSUER, sub);
        TestUtils.endSession(true);

        store.add(ada.getId(), ISSUER, sub);
        assertThrows(WebloggerException.class, () -> store.add(bob.getId(), ISSUER, sub));
        TestUtils.endSession(true);

        assertEquals(List.of(new SsoIdentity(ISSUER, sub)), store.of(ada.getId()));
        assertEquals(List.of(), store.of(bob.getId()));
    }

    @Test
    void removeTakesOnlyThatIssuersRowsOfThatAccount() throws Exception {
        store.add(ada.getId(), ISSUER, sub);
        store.add(ada.getId(), OTHER, sub);
        store.add(bob.getId(), ISSUER, sub + "-bob");

        store.remove(ada.getId(), ISSUER);
        TestUtils.endSession(true);

        assertEquals(List.of(new SsoIdentity(OTHER, sub)), store.of(ada.getId()));
        assertEquals(List.of(new SsoIdentity(ISSUER, sub + "-bob")), store.of(bob.getId()));
    }

    /** What tells a connection from a later one of the same identity (SessionRights). */
    @Test
    void aRowAddedAgainIsAnotherConnection() throws Exception {
        store.add(ada.getId(), ISSUER, sub);
        TestUtils.endSession(true);
        Optional<Long> first = store.connectedAt(ada.getId(), ISSUER, sub);
        assertTrue(first.isPresent());
        store.add(ada.getId(), ISSUER, sub);
        TestUtils.endSession(true);
        assertEquals(first, store.connectedAt(ada.getId(), ISSUER, sub), "held already, so unchanged");
        assertEquals(Optional.empty(), store.connectedAt(bob.getId(), ISSUER, sub));
        assertEquals(Optional.empty(), store.connectedAt(ada.getId(), OTHER, sub));

        store.remove(ada.getId(), ISSUER);
        TestUtils.endSession(true);
        // The row is dated by the millisecond in which its transaction starts, which is the next statement. A person's
        // reconnecting takes a trip through the realm; this does not.
        Thread.sleep(5);
        assertEquals(Optional.empty(), store.connectedAt(ada.getId(), ISSUER, sub));
        store.add(ada.getId(), ISSUER, sub);
        TestUtils.endSession(true);
        assertNotEquals(first, store.connectedAt(ada.getId(), ISSUER, sub));
    }

    @Test
    void moveAllGivesEveryRowToTheOtherAccount() throws Exception {
        store.add(ada.getId(), ISSUER, sub);
        store.add(ada.getId(), OTHER, sub);

        store.moveAll(ada.getId(), bob.getId());
        TestUtils.endSession(true);

        assertEquals(List.of(), store.of(ada.getId()));
        assertEquals(List.of(new SsoIdentity(ISSUER, sub), new SsoIdentity(OTHER, sub)), store.of(bob.getId()));
    }

    @Test
    void removingTheAccountRemovesItsRows() throws Exception {
        store.add(ada.getId(), ISSUER, sub);
        TestUtils.endSession(true);
        TestUtils.teardownUser(created.remove(0));
        TestUtils.endSession(true);

        assertEquals(Optional.empty(), store.findUserId(ISSUER, sub));
    }

    @Test
    void aStoreThatCannotAnswerSaysSo() {
        Query broken = mock(Query.class);
        when(broken.setParameter(anyInt(), any()))
                .thenReturn(broken);
        when(broken.getResultList()).thenThrow(new PersistenceException("down"));
        when(broken.executeUpdate()).thenThrow(new PersistenceException("down"));
        JPAPersistenceStrategy strategy = mock(JPAPersistenceStrategy.class);
        when(strategy.getNativeQuery(anyString())).thenReturn(broken);
        SsoIdentityStore failing = new SsoIdentityStore(strategy);

        assertThrows(WebloggerException.class, () -> failing.findUserId(ISSUER, sub));
        assertThrows(WebloggerException.class, () -> failing.of("u"));
        assertThrows(WebloggerException.class, () -> failing.connectedAt("u", ISSUER, sub));
        assertThrows(WebloggerException.class, () -> failing.add("u", ISSUER, sub));
        assertThrows(WebloggerException.class, () -> failing.remove("u", ISSUER));
        assertThrows(WebloggerException.class, () -> failing.moveAll("u", "v"));
    }

    private User account(String prefix) throws Exception {
        User user = TestUtils.setupUser(prefix + System.nanoTime());
        created.add(user.getUserName());
        return user;
    }
}
