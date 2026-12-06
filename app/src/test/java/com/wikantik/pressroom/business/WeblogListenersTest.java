package com.wikantik.pressroom.business;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.analytics.AnalyticsManager;
import com.wikantik.pressroom.business.search.IndexManager;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.business.WeblogChanged.Kind;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** What each weblog listener does for each kind of write, and that search never fails a write. */
class WeblogListenersTest {

    private final Weblogger tier = mock(Weblogger.class);
    private final AnalyticsManager analytics = mock(AnalyticsManager.class);
    private final IndexManager index = mock(IndexManager.class);
    private final Weblog weblog = new Weblog();

    WeblogListenersTest() {
        when(tier.getAnalyticsManager()).thenReturn(analytics);
        when(tier.getIndexManager()).thenReturn(index);
        weblog.setHandle("h");
    }

    @Test
    void analyticsSeesAddedAndSavedButNotRemoved() {
        WeblogAnalyticsNotifier notifier = new WeblogAnalyticsNotifier(tier);
        notifier.weblogChanged(new WeblogChanged(weblog, Kind.REMOVED));
        verifyNoInteractions(analytics);
        notifier.weblogChanged(new WeblogChanged(weblog, Kind.ADDED));
        notifier.weblogChanged(new WeblogChanged(weblog, Kind.SAVED));
        org.mockito.Mockito.verify(analytics, org.mockito.Mockito.times(2)).weblogSaved(weblog);
    }

    @Test
    void searchNotesASaveAndDropsARemovalButIgnoresAnAddition() throws Exception {
        WeblogIndexer indexer = new WeblogIndexer(tier);
        indexer.weblogChanged(new WeblogChanged(weblog, Kind.ADDED));
        verifyNoInteractions(index);
        indexer.weblogChanged(new WeblogChanged(weblog, Kind.SAVED));
        verify(index).noteWeblog(weblog);
        indexer.weblogChanged(new WeblogChanged(weblog, Kind.REMOVED));
        verify(index).removeWeblogIndex(weblog);
    }

    @Test
    void searchTroubleIsLoggedNotThrown() throws Exception {
        doThrow(new IllegalStateException("x")).when(index).noteWeblog(weblog);
        doThrow(new WebloggerException("y")).when(index).removeWeblogIndex(weblog);
        WeblogIndexer indexer = new WeblogIndexer(tier);
        indexer.weblogChanged(new WeblogChanged(weblog, Kind.SAVED));
        indexer.weblogChanged(new WeblogChanged(weblog, Kind.REMOVED));
        verify(index).noteWeblog(weblog);
        verify(index).removeWeblogIndex(weblog);
    }
}
