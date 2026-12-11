/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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
package com.wikantik.pressroom.ui.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.ListmonkClient;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;

/**
 * What {@link EntryNewsletter} sends and when it refuses. Titles are stored
 * HTML-escaped, so the email subject (plain text) is the title as typed and the
 * heading carries the stored form once, not twice.
 */
class EntryNewsletterTest {

    private final Weblogger weblogger = mock(Weblogger.class);
    private final ListmonkClient client = mock(ListmonkClient.class);
    private WeblogEntry entry;

    @BeforeEach
    void setUp() throws Exception {
        Weblog weblog = new Weblog();
        weblog.setNewsletterListUuid("list-uuid");
        EntryRenderer renderer = mock(EntryRenderer.class);
        when(renderer.transformedText(any())).thenReturn("<p>Body</p>");
        when(weblogger.getEntryRenderer()).thenReturn(renderer);
        when(weblogger.getWeblogEntryManager()).thenReturn(mock(WeblogEntryManager.class));
        when(client.isCampaignConfigured()).thenReturn(true);
        entry = new WeblogEntry();
        entry.setId("e-newsletter");
        entry.setWebsite(weblog);
        entry.setTitle("Caf&eacute; &amp; &quot;Rome&quot;");
        entry.setStatus(WeblogEntry.PubStatus.PUBLISHED);
    }

    @Test
    void theSubjectIsThePlainTitleAndTheHeadingIsEscapedOnce() throws Exception {
        EntryNewsletter.Result result = EntryNewsletter.send(weblogger, () -> client, entry, "https://x.test/a");

        assertEquals(EntryNewsletter.Outcome.SENT, result.outcome());
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(client).sendCampaign(anyString(), subject.capture(), html.capture());
        assertEquals("Café & \"Rome\"", subject.getValue(), "a subject line is plain text");
        assertTrue(html.getValue().startsWith("<h1>Caf&eacute; &amp; &quot;Rome&quot;</h1>"), html.getValue());
    }

    /**
     * A second request for an entry whose campaign is still being created (a
     * double click; the API and the editor both) must not create a second
     * campaign: the stamp is written only after Listmonk answers, so it cannot
     * stop a send that overlaps one in flight.
     */
    @Test
    void anOverlappingSecondSendOfTheSameEntryIsRefusedNotMailedTwice() throws Exception {
        CountDownLatch inFlight = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            inFlight.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return null;
        }).when(client).sendCampaign(anyString(), anyString(), anyString());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<EntryNewsletter.Result> first = pool.submit(
                    () -> EntryNewsletter.send(weblogger, () -> client, entry, "https://x.test/a"));
            assertTrue(inFlight.await(10, TimeUnit.SECONDS));

            EntryNewsletter.Result second = EntryNewsletter.send(weblogger, () -> client, entry, "https://x.test/a");

            assertEquals(EntryNewsletter.Outcome.ALREADY_SENT, second.outcome());
            release.countDown();
            assertEquals(EntryNewsletter.Outcome.SENT, first.get(10, TimeUnit.SECONDS).outcome());
            verify(client, times(1)).sendCampaign(anyString(), anyString(), anyString());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
