package com.wikantik.pressroom.business;

import java.util.ArrayList;
import java.util.List;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Host-header normalisation, which decides whether a request resolves at all,
 * and the registry's behaviour as an instance that is handed its
 * {@code WeblogManager} (DI wave, plan Task 4) rather than locating it.
 */
class VirtualHostRegistryTest {

    @Test
    void aPortIsStripped() {
        assertEquals("b.example.com", VirtualHostRegistry.normalise("b.example.com:8443"));
    }

    @Test
    void caseIsFolded() {
        assertEquals("b.example.com", VirtualHostRegistry.normalise("B.Example.COM"));
    }

    /** A fully-qualified name with the root label is the same host. */
    @Test
    void aTrailingDotIsStripped() {
        assertEquals("b.example.com", VirtualHostRegistry.normalise("b.example.com."));
    }

    @Test
    void nullAndBlankNormaliseToNull() {
        assertNull(VirtualHostRegistry.normalise(null));
        assertNull(VirtualHostRegistry.normalise("   "));
    }

    /**
     * An IPv6 literal Host header is bracketed and contains colons that are not
     * a port separator. Stripping at the first colon would corrupt it, so the
     * brackets are kept and only a port after the closing bracket is removed.
     */
    @Test
    void anIpv6LiteralKeepsItsColons() {
        assertEquals("[::1]", VirtualHostRegistry.normalise("[::1]:8080"));
        assertEquals("[::1]", VirtualHostRegistry.normalise("[::1]"));
    }

    // ------------------------------------------------------------ log capture

    /** Captures the log events VirtualHostRegistry's own logger actually emits. */
    private static final class CapturingAppender extends AbstractAppender {
        private final List<LogEvent> events = new ArrayList<>();

        CapturingAppender() {
            super("virtual-host-registry-test-appender", null, null, false, null);
        }

        @Override
        public void append(LogEvent event) {
            events.add(event.toImmutable());
        }
    }

    private CapturingAppender appender;
    private Logger logger;
    private Level previousLevel;

    private void startCapturingLogs() {
        logger = (Logger) LogManager.getLogger(VirtualHostRegistry.class);
        previousLevel = logger.getLevel();
        appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.ALL);
    }

    @AfterEach
    void stopCapturingLogs() {
        if (logger != null) {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
        }
        if (appender != null) {
            appender.stop();
        }
    }

    // ------------------------------------------ the injected-manager instance

    private static Weblog weblogWithDomain(String handle, String domain) {
        Weblog w = new Weblog();
        w.setHandle(handle);
        w.setCustomDomain(domain);
        return w;
    }

    private static WeblogManager managerWith(Weblog... weblogs) throws WebloggerException {
        WeblogManager manager = mock(WeblogManager.class);
        when(manager.getWeblogs(null, null, null, null, 0, -1)).thenReturn(List.of(weblogs));
        return manager;
    }

    @Test
    void resolvesAHostThroughTheManagerItWasGiven() throws WebloggerException {
        VirtualHostRegistry registry =
                new VirtualHostRegistry(managerWith(weblogWithDomain("b", "B.Example.com:443")));

        assertEquals("b", registry.handleFor("b.example.com"));
        assertEquals("b.example.com", registry.hostFor("b"));
        assertNull(registry.handleFor("other.example.com"));
        assertNull(registry.hostFor("nobody"));
        assertNull(registry.hostFor(null));
    }

    /** The map is built once and cached; {@code invalidate()} is what rebuilds it. */
    @Test
    void invalidateRebuildsFromTheManagerOnTheNextRead() throws WebloggerException {
        WeblogManager manager = managerWith(weblogWithDomain("b", "b.example.com"));
        VirtualHostRegistry registry = new VirtualHostRegistry(manager);

        registry.handleFor("b.example.com");
        registry.handleFor("b.example.com");
        verify(manager, times(1)).getWeblogs(null, null, null, null, 0, -1);

        registry.invalidate();
        registry.handleFor("b.example.com");
        verify(manager, times(2)).getWeblogs(null, null, null, null, 0, -1);
    }

    /**
     * M9: once the tier is up, an exception here means every custom domain
     * stops resolving site-wide -- that must not be a debug-only line nobody
     * enables in production. (The pre-bootstrap "expected, stay quiet" case is
     * the callers' guard -- the filters and the mapper ask
     * {@code WebloggerProvider.isBootstrapped()} before touching the registry.)
     */
    @Test
    void mapFailureLogsAtWarn() throws WebloggerException {
        startCapturingLogs();
        WeblogManager manager = mock(WeblogManager.class);
        when(manager.getWeblogs(null, null, null, null, 0, -1))
                .thenThrow(new WebloggerException("boom"));

        assertNull(new VirtualHostRegistry(manager).handleFor("anything.example.com"));

        assertTrue(appender.events.stream().anyMatch(e -> e.getLevel() == Level.WARN),
                "map() must log at WARN, so a live failure is not silently invisible at the "
                        + "default log level");
    }

    /**
     * A build an invalidation overtook -- it read the weblogs before a save
     * committed and finished after that commit's invalidate() -- answers the
     * read that ran it, but is not kept: it wrote the cache after the
     * invalidation and so reinstalled the old map, with nothing left to
     * invalidate it again.
     */
    @Test
    void aBuildOvertakenByAnInvalidationIsNotKept() throws WebloggerException {
        WeblogManager manager = mock(WeblogManager.class);
        VirtualHostRegistry registry = new VirtualHostRegistry(manager);
        when(manager.getWeblogs(null, null, null, null, 0, -1))
                .thenAnswer(read -> {
                    registry.invalidate();   // the save commits while this build is under way
                    return List.of(weblogWithDomain("b", "old.example.com"));
                })
                .thenReturn(List.of(weblogWithDomain("b", "new.example.com")));

        assertEquals("b", registry.handleFor("old.example.com"));

        assertEquals("new.example.com", registry.hostFor("b"), "the next read rebuilds");
    }

    /**
     * Inside a unit of work with uncommitted changes the weblogs read may be
     * ones that never commit, so a map built there answers that read and is
     * not kept for everyone else.
     */
    @Test
    void aMapBuiltInsideUncommittedWorkIsNotKept() throws WebloggerException {
        WeblogManager manager = managerWith(weblogWithDomain("b", "b.example.com"));
        boolean[] uncommitted = {true};
        VirtualHostRegistry registry = new VirtualHostRegistry(manager, () -> uncommitted[0]);

        assertEquals("b", registry.handleFor("b.example.com"));
        assertEquals("b", registry.handleFor("b.example.com"));
        verify(manager, times(2)).getWeblogs(null, null, null, null, 0, -1);

        uncommitted[0] = false;
        registry.handleFor("b.example.com");
        registry.handleFor("b.example.com");
        verify(manager, times(3)).getWeblogs(null, null, null, null, 0, -1);
    }

    /** A failed build is not cached: the next read tries the manager again. */
    @Test
    void aFailedBuildIsNotCached() throws WebloggerException {
        WeblogManager manager = mock(WeblogManager.class);
        when(manager.getWeblogs(null, null, null, null, 0, -1))
                .thenThrow(new WebloggerException("boom"))
                .thenReturn(List.of(weblogWithDomain("b", "b.example.com")));
        VirtualHostRegistry registry = new VirtualHostRegistry(manager);

        assertNull(registry.handleFor("b.example.com"));
        assertEquals("b", registry.handleFor("b.example.com"));
    }

    // ------------------------------------------------------------ www twins

    @Test
    void aBareHostWhoseWwwTwinIsACustomDomainNamesThatTwin() throws WebloggerException {
        VirtualHostRegistry registry =
                new VirtualHostRegistry(managerWith(weblogWithDomain("jake", "www.jakefear.com")));

        assertEquals("www.jakefear.com", registry.twinHostFor("JakeFear.com:443"));
    }

    @Test
    void aWwwHostWhoseBareTwinIsACustomDomainNamesThatTwin() throws WebloggerException {
        VirtualHostRegistry registry =
                new VirtualHostRegistry(managerWith(weblogWithDomain("maiia", "maiiavorobiova.com")));

        assertEquals("maiiavorobiova.com", registry.twinHostFor("www.maiiavorobiova.com"));
    }

    /** A host that is a custom domain itself is served, never sent to its twin. */
    @Test
    void aHostThatIsACustomDomainHasNoTwin() throws WebloggerException {
        VirtualHostRegistry registry = new VirtualHostRegistry(managerWith(
                weblogWithDomain("a", "example.com"), weblogWithDomain("b", "www.example.com")));

        assertNull(registry.twinHostFor("example.com"));
        assertNull(registry.twinHostFor("www.example.com"));
    }

    @Test
    void aHostWhoseTwinIsNoCustomDomainHasNoTwin() throws WebloggerException {
        VirtualHostRegistry registry =
                new VirtualHostRegistry(managerWith(weblogWithDomain("jake", "www.jakefear.com")));

        assertNull(registry.twinHostFor("blog.wikantik.com"));
        assertNull(registry.twinHostFor(null));
    }

    /** Only a whole leading {@code www.} label is taken off, and never down to a single label. */
    @Test
    void wwwIsStrippedOnlyAsAWholeLabelAboveASingleLabel() throws WebloggerException {
        VirtualHostRegistry registry = new VirtualHostRegistry(managerWith(
                weblogWithDomain("a", "localhost"), weblogWithDomain("b", "jakefear.com")));

        assertNull(registry.twinHostFor("www.localhost"));
        assertNull(registry.twinHostFor("wwwjakefear.com"));
    }

}
