package com.wikantik.pressroom.business.jpa;

import java.lang.reflect.Field;
import java.util.Date;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.analytics.AnalyticsManager;
import com.wikantik.pressroom.business.search.IndexManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * The weblog manager tells analytics and search about a committed weblog
 * write (added, saved, removed) and about nothing that never commits; one of
 * them failing does not cost the other. Against the real database, the
 * manager under test being a second instance on the suite's strategy over a
 * business tier whose analytics and search managers are mocks.
 *
 * <p>Characterisation test: written before the refactor to a listener
 * publication, passes against the old code.
 */
class WeblogChangePublicationTest {

    private User user;
    private Weblog weblog;
    private AnalyticsManager analytics;
    private IndexManager index;
    private Weblogger tier;
    private JPAWeblogManagerImpl manager;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("weblogchangeuser");
        weblog = TestUtils.setupWeblog("weblogchangeblog", user);
        TestUtils.endSession(true);

        Weblogger real = TestUtils.weblogger();
        analytics = mock(AnalyticsManager.class);
        index = mock(IndexManager.class);
        tier = mock(Weblogger.class, delegatesTo(real));
        doReturn(analytics).when(tier).getAnalyticsManager();
        doReturn(index).when(tier).getIndexManager();
        Field f = real.getWeblogManager().getClass().getDeclaredField("strategy");
        f.setAccessible(true);
        manager = ManagerUnderTest.over(tier, (JPAPersistenceStrategy) f.get(real.getWeblogManager()),
                real.getVirtualHostRegistry());
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        try {
            TestUtils.teardownWeblog(weblog.getId());
        } catch (WebloggerException e) {
            // a test that removed it already
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private Weblog stored() throws Exception {
        return TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
    }

    @Test
    void aSaveTellsAnalyticsThenSearchOnlyAfterTheCommit() throws Exception {
        Weblog saved = stored();
        manager.saveWeblog(saved);
        verifyNoInteractions(analytics, index);

        tier.flush();
        InOrder order = inOrder(analytics, index);
        order.verify(analytics).weblogSaved(saved);
        order.verify(index).noteWeblog(saved);
    }

    @Test
    void aSaveThatNeverCommitsTellsNoOne() throws Exception {
        manager.saveWeblog(stored());
        TestUtils.weblogger().release();
        TestUtils.weblogger().flush();

        verifyNoInteractions(analytics, index);
    }

    @Test
    void aRemovalTellsSearchAloneAfterTheCommit() throws Exception {
        Weblog saved = stored();
        manager.removeWeblog(saved);
        verify(index, never()).removeWeblogIndex(any());

        tier.flush();
        verify(index).removeWeblogIndex(saved);
        verifyNoInteractions(analytics);
    }

    @Test
    void anAdditionTellsAnalyticsAlone() throws Exception {
        Weblog added = new Weblog();
        added.setName("Added");
        added.setTagline("Added");
        added.setHandle("weblogchangeadded");
        added.setEmailAddress("added@dev.null");
        added.setEditorTheme("journal");
        added.setLocale("en_US");
        added.setTimeZone("America/Los_Angeles");
        added.setDateCreated(new Date());
        added.setCreatorUserName(user.getUserName());
        try {
            manager.addWeblog(added);
            tier.flush();
            verify(analytics).weblogSaved(added);
            verifyNoInteractions(index);
        } finally {
            TestUtils.endSession(false);
            TestUtils.teardownWeblog(added.getId());
        }
    }

    @Test
    void analyticsFailingDoesNotStopSearch() throws Exception {
        Weblog saved = stored();
        doThrow(new IllegalStateException("analytics down")).when(analytics).weblogSaved(saved);
        manager.saveWeblog(saved);
        tier.flush();

        verify(index).noteWeblog(saved);
    }

    @Test
    void searchFailingDoesNotFailTheSave() throws Exception {
        Weblog saved = stored();
        doThrow(new IllegalStateException("index down")).when(index).noteWeblog(saved);
        manager.saveWeblog(saved);
        tier.flush();

        verify(analytics).weblogSaved(saved);
    }
}
