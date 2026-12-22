package com.wikantik.pressroom.business.search.lucene;

import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.runnable.ThreadManager;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An interrupted thread that asks for an index operation must still be
 * interrupted afterwards. The manager used to log the {@link InterruptedException}
 * and carry on with the flag cleared, so a request thread that was being told to
 * stop never learned it.
 */
class LuceneIndexManagerInterruptTest {

    @AfterEach
    void clearTheFlag() {
        Thread.interrupted();
    }

    @Test
    void anInterruptedBackgroundScheduleKeepsTheInterruptFlag() throws Exception {
        ThreadManager threads = mock(ThreadManager.class);
        doThrow(new InterruptedException("stop")).when(threads).executeInBackground(any());

        manager(threads).addEntryReIndexOperation(mock(WeblogEntry.class));

        assertTrue(Thread.currentThread().isInterrupted(),
                "swallowing InterruptedException must restore the thread's interrupt flag");
    }

    @Test
    void anInterruptedForegroundRunKeepsTheInterruptFlag() throws Exception {
        ThreadManager threads = mock(ThreadManager.class);
        doThrow(new InterruptedException("stop")).when(threads).executeInForeground(any());

        manager(threads).removeEntryIndexOperation(mock(WeblogEntry.class));

        assertTrue(Thread.currentThread().isInterrupted(),
                "swallowing InterruptedException must restore the thread's interrupt flag");
    }

    private static LuceneIndexManager manager(ThreadManager threads) {
        Weblogger pressroom = mock(Weblogger.class);
        when(pressroom.getThreadManager()).thenReturn(threads);
        return new LuceneIndexManager(pressroom);
    }
}
