package com.wikantik.pressroom.business.jpa;

import java.util.List;

import com.wikantik.pressroom.business.VirtualHostRegistry;
import com.wikantik.pressroom.business.WeblogAnalyticsNotifier;
import com.wikantik.pressroom.business.WeblogIndexer;
import com.wikantik.pressroom.business.Weblogger;

/** Builds the weblog manager the way the bean config does, over a given business tier. */
final class ManagerUnderTest {

    private ManagerUnderTest() {
    }

    static JPAWeblogManagerImpl over(Weblogger tier, JPAPersistenceStrategy strategy,
                                     VirtualHostRegistry virtualHosts) {
        return new JPAWeblogManagerImpl(tier, strategy, virtualHosts,
                List.of(new WeblogAnalyticsNotifier(tier), new WeblogIndexer(tier)));
    }
}
