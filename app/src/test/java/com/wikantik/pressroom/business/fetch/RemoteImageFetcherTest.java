package com.wikantik.pressroom.business.fetch;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import com.wikantik.pressroom.business.ContentHashes;
import com.wikantik.pressroom.business.MediaKinds;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteImageFetcherTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 9, 9};
    private static final String NOT_PUBLIC = "That address is not on the public internet.";

    private HttpServer server;
    private ExecutorService handlers;
    private RemoteImageFetcher fetcher;
    private final AtomicInteger hits = new AtomicInteger();
    @TempDir
    Path spool;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        // A pool, not the dispatcher thread: a stalled handler must not block stop().
        handlers = Executors.newCachedThreadPool();
        server.setExecutor(handlers);
        server.start();
        fetcher = new RemoteImageFetcher(permissive(Duration.ofSeconds(2)), spool);
    }

    @AfterEach
    void stop() {
        fetcher.close();
        server.stop(0);
        handlers.shutdownNow();
    }

    private static RemoteImageFetcher.Policy permissive(Duration deadline) {
        return new RemoteImageFetcher.Policy(a -> true, true, Duration.ofSeconds(2), deadline, 3);
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private void serve(String path, int status, String contentType, byte[] body) {
        server.createContext(path, exchange -> {
            hits.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
    }

    private void redirect(String path, String location) {
        server.createContext(path, exchange -> {
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
    }

    private static String refusal(RemoteImageFetcher f, String url, long max) {
        return assertThrows(FetchRefusal.class, () -> f.fetch(url, max, null)).getMessage();
    }

    @Test
    void fetchesAJpegNamedFromTheUrlWithTheDetectedExtension() throws Exception {
        serve("/photos/sunset", 200, "image/jpeg", JPEG);
        FetchedImage image = fetcher.fetch(url("/photos/sunset?w=800"), 1024, null);
        assertEquals("sunset.jpg", image.fileName());
        assertEquals(ImageKind.JPEG, image.kind());
        assertArrayEquals(JPEG, image.bytes());
        assertEquals(JPEG.length, image.size());
    }

    @Test
    void theTypeComesFromTheBytesNotTheHeaderAndThePreferredNameWins() throws Exception {
        serve("/x.jpg", 200, "text/plain", PNG);
        FetchedImage image = fetcher.fetch(url("/x.jpg"), 1024, "Harbour at dusk.jpeg");
        assertEquals(ImageKind.PNG, image.kind());
        assertEquals("Harbour-at-dusk.png", image.fileName());
    }

    @Test
    void aUrlWithNoUsableNameIsCalledImage() throws Exception {
        serve("/", 200, "image/png", PNG);
        assertEquals("image.png", fetcher.fetch(url("/"), 1024, "  ").fileName());
        assertEquals("image.png", fetcher.fetch(url("/"), 1024, "...").fileName());
    }

    @Test
    void aNameIsReducedToSafeCharactersAndAHundredOfThem() {
        URI any = URI.create("https://example.com/a");
        assertEquals("photo.jpg", RemoteImageFetcher.fileName(null, URI.create("https://example.com/photo?id=7"),
                "jpg"));
        assertEquals("etc-passwd.gif", RemoteImageFetcher.fileName("../etc/passwd", any, "gif"));
        assertEquals("hidden.webp", RemoteImageFetcher.fileName(".hidden", any, "webp"));
        assertEquals("x".repeat(100) + ".png", RemoteImageFetcher.fileName("x".repeat(300), any, "png"));
    }

    @Test
    void theRequestNamesPressroomAndAsksForImagesUncompressed() throws Exception {
        AtomicReference<Headers> seen = new AtomicReference<>();
        server.createContext("/who", exchange -> {
            seen.set(exchange.getRequestHeaders());
            exchange.sendResponseHeaders(200, JPEG.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(JPEG);
            }
        });
        fetcher.fetch(url("/who"), 1024, null);
        assertTrue(seen.get().getFirst("User-Agent").matches("Pressroom/\\S+"), seen.get().getFirst("User-Agent"));
        assertTrue(seen.get().getFirst("Accept").startsWith("image/"), seen.get().getFirst("Accept"));
        assertNull(seen.get().getFirst("Accept-Encoding"));
    }

    @Test
    void htmlAnSvgAndAnEmptyBodyAreNotImages() {
        serve("/fake.jpg", 200, "image/jpeg", "<!doctype html><p>hi".getBytes(StandardCharsets.US_ASCII));
        serve("/logo.svg", 200, "image/svg+xml",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.US_ASCII));
        serve("/empty", 200, "image/png", new byte[0]);
        for (String path : new String[] {"/fake.jpg", "/logo.svg", "/empty"}) {
            assertEquals("Not a JPEG, PNG, GIF or WebP image.", refusal(fetcher, url(path), 1024), path);
        }
    }

    @Test
    void aNon200AnswerIsReported() {
        serve("/gone", 404, "text/plain", "no".getBytes(StandardCharsets.US_ASCII));
        assertEquals("The server answered 404.", refusal(fetcher, url("/gone"), 1024));
    }

    @Test
    void threeRedirectsAreFollowedAndAFourthIsRefused() throws Exception {
        serve("/final", 200, "image/jpeg", JPEG);
        redirect("/r1", "/final");
        redirect("/r2", "/r1");
        redirect("/r3", "/r2");
        redirect("/r4", "/r3");
        assertEquals(ImageKind.JPEG, fetcher.fetch(url("/r3"), 1024, null).kind());
        assertTrue(refusal(fetcher, url("/r4"), 1024).startsWith("The server redirected more than 3 times"));
    }

    @Test
    void aRedirectToARefusedAddressIsRefused() {
        RemoteImageFetcher strict = new RemoteImageFetcher(new RemoteImageFetcher.Policy(
                a -> "127.0.0.1".equals(a.getHostAddress()), true, Duration.ofSeconds(2), Duration.ofSeconds(2), 3));
        try {
            redirect("/to-metadata", "http://169.254.169.254/latest/meta-data/");
            assertEquals(NOT_PUBLIC, refusal(strict, url("/to-metadata"), 1024));
        } finally {
            strict.close();
        }
    }

    @Test
    void aRedirectIsCheckedAsANewUrl() {
        redirect("/to-ftp", "ftp://example.com/a.jpg");
        redirect("/to-nohost", "http://127.1/a.jpg");
        redirect("/to-garbage", "http://exa mple.com/");
        serve("/final", 200, "image/jpeg", JPEG);
        redirect("/to-userinfo", "http://user:pw@127.0.0.1:" + server.getAddress().getPort() + "/final");
        assertEquals("A URL with a user name or password is not fetched.",
                refusal(fetcher, url("/to-userinfo"), 1024));
        assertEquals(0, hits.get());
        assertEquals("Only http and https URLs are fetched.", refusal(fetcher, url("/to-ftp"), 1024));
        assertEquals("That is not a valid http or https URL.", refusal(fetcher, url("/to-nohost"), 1024));
        assertEquals("The server sent an invalid redirect.", refusal(fetcher, url("/to-garbage"), 1024));
    }

    @Test
    void aBodyOverTheLimitIsRefusedWithOrWithoutAContentLength() {
        serve("/big", 200, "image/jpeg", new byte[2048]);
        server.createContext("/chunked", exchange -> {
            exchange.sendResponseHeaders(200, 0); // chunked: no Content-Length
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(JPEG);
                out.write(new byte[4096]);
            }
        });
        assertTrue(refusal(fetcher, url("/big"), 1024).startsWith("Larger than this site's"));
        assertTrue(refusal(fetcher, url("/chunked"), 1024).startsWith("Larger than this site's"));
    }

    @Test
    void aBodyExactlyAtTheLimitIsAccepted() throws Exception {
        serve("/exact", 200, "image/jpeg", JPEG);
        assertArrayEquals(JPEG, fetcher.fetch(url("/exact"), JPEG.length, null).bytes());
        assertTrue(refusal(fetcher, url("/exact"), JPEG.length - 1).startsWith("Larger than this site's"));
    }

    /**
     * Closing an HttpClient response whose body is unread drains the body so
     * the connection can be reused. Over the limit, the fetch must drop the
     * connection instead: an endless body would otherwise be read until the
     * deadline, long after the answer is known.
     */
    @Test
    void anEndlessBodyIsAbandonedAtTheLimitNotDrained() {
        server.createContext("/endless", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            byte[] chunk = new byte[64 * 1024];
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(JPEG);
                while (!Thread.currentThread().isInterrupted()) {
                    out.write(chunk);
                }
            }
        });
        RemoteImageFetcher patient = new RemoteImageFetcher(permissive(Duration.ofSeconds(30)));
        try {
            long started = System.nanoTime();
            assertTrue(refusal(patient, url("/endless"), 1024).startsWith("Larger than this site's"));
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 10_000);
        } finally {
            patient.close();
        }
    }

    @Test
    void aServerThatStopsSendingIsAbandonedAtTheDeadline() {
        server.createContext("/stall", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            out.write(JPEG);
            out.flush();
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        RemoteImageFetcher quick = new RemoteImageFetcher(new RemoteImageFetcher.Policy(
                a -> true, true, Duration.ofSeconds(1), Duration.ofMillis(500), 3));
        try {
            long started = System.nanoTime();
            assertEquals("The server took too long.", refusal(quick, url("/stall"), 1 << 20));
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 3000);
        } finally {
            quick.close();
        }
    }

    /**
     * A server that keeps sending, slowly, never trips the socket timeout: each
     * read gets a byte well inside it. Only the whole-fetch deadline stops it.
     */
    @Test
    void aServerThatTricklesIsAbandonedAtTheWholeFetchDeadline() {
        server.createContext("/trickle", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(JPEG);
                out.flush();
                for (int i = 0; i < 40; i++) { // about 6 s, then a complete image
                    Thread.sleep(150);
                    out.write(0);
                    out.flush();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        RemoteImageFetcher deadlined = new RemoteImageFetcher(permissive(Duration.ofSeconds(1)));
        try {
            long started = System.nanoTime();
            assertEquals("The server took too long.", refusal(deadlined, url("/trickle"), 1 << 20));
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 4000);
        } finally {
            deadlined.close();
        }
    }

    /**
     * The deadline can pass while the client is still connecting, here while
     * it resolves the host. The client then fails with a runtime exception
     * rather than an IOException; that is "too long" too, never a 500.
     */
    @Test
    void aDeadlineThatPassesWhileConnectingIsTooLong() {
        serve("/slow-lookup", 200, "image/jpeg", JPEG);
        RemoteImageFetcher slowLookup = new RemoteImageFetcher(new RemoteImageFetcher.Policy(a -> {
            pause(Duration.ofMillis(600));
            return true;
        }, true, Duration.ofSeconds(2), Duration.ofMillis(200), 3));
        try {
            // A host name, not a literal: only the client's resolver consults the slow policy.
            assertEquals("The server took too long.", refusal(slowLookup,
                    "http://localhost:" + server.getAddress().getPort() + "/slow-lookup", 1024));
        } finally {
            slowLookup.close();
        }
    }

    /**
     * A JVM-wide SOCKS proxy (socksProxyHost, or the default ProxySelector)
     * would otherwise carry the connection: the JDK's plain Socket asks the
     * selector about every socket:// connection it makes.
     */
    @Test
    void noJvmWideProxyIsConsulted() throws Exception {
        serve("/direct", 200, "image/jpeg", JPEG);
        String ours = ":" + server.getAddress().getPort();
        List<URI> asked = new CopyOnWriteArrayList<>();
        ProxySelector previous = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                if (String.valueOf(uri.getAuthority()).endsWith(ours)) {
                    asked.add(uri);
                }
                return previous == null ? List.of(Proxy.NO_PROXY) : previous.select(uri);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException e) {
                // nothing to remember
            }
        });
        try {
            assertEquals(ImageKind.JPEG, fetcher.fetch(url("/direct"), 1024, null).kind());
        } finally {
            ProxySelector.setDefault(previous);
        }
        assertEquals(List.of(), asked);
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aSpentDeadlineRefusesBeforeAnyRequest() {
        serve("/never", 200, "image/jpeg", JPEG);
        RemoteImageFetcher spent = new RemoteImageFetcher(permissive(Duration.ZERO));
        try {
            assertEquals("The server took too long.", refusal(spent, url("/never"), 1024));
        } finally {
            spent.close();
        }
        assertEquals(0, hits.get());
    }

    @Test
    void aServerThatIsNotListeningIsUnreachable() throws Exception {
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        assertEquals("The server could not be reached.",
                refusal(fetcher, "http://127.0.0.1:" + closedPort + "/a.jpg", 1024));
    }

    @Test
    void aHostThatDoesNotResolveIsNotFound() {
        // .invalid never resolves (RFC 6761). A long deadline, so a slow resolver
        // is still "not found" rather than "took too long".
        RemoteImageFetcher patient = new RemoteImageFetcher(permissive(Duration.ofSeconds(30)));
        try {
            assertEquals("That host could not be found.",
                    refusal(patient, "http://no-such-host.invalid/a.jpg", 1024));
        } finally {
            patient.close();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "ftp://example.com/a.jpg          | Only http and https URLs are fetched.",
            "file:///etc/passwd               | Only http and https URLs are fetched.",
            "http://example.com:8080/a.jpg    | Only ports 80 and 443 are fetched.",
            "https://example.com:8443/a.jpg   | Only ports 80 and 443 are fetched.",
            "http://user:pw@example.com/a.jpg | A URL with a user name or password is not fetched.",
            "http://user@example.com/a.jpg    | A URL with a user name or password is not fetched.",
            "not a url                        | That is not a valid http or https URL.",
            "/relative.jpg                    | That is not a valid http or https URL."})
    void theProductionPolicyRefusesTheseUrlsBeforeConnecting(String url, String detail) {
        RemoteImageFetcher production = new RemoteImageFetcher();
        try {
            assertEquals(detail, refusal(production, url, 1024));
        } finally {
            production.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1/", "HTTPS://127.0.0.1/", "http://[::1]/", "http://[::ffff:127.0.0.1]/",
            "http://10.0.0.1/", "http://169.254.169.254/", "http://localhost/", "http://[fe80::1%25nosuchif]/"})
    void theProductionPolicyRefusesInternalAddresses(String url) {
        RemoteImageFetcher production = new RemoteImageFetcher();
        try {
            assertEquals(NOT_PUBLIC, refusal(production, url, 1024));
        } finally {
            production.close();
        }
        assertEquals(0, hits.get());
    }

    @Test
    void aDecimalIpv4LiteralIsRefusedEitherWay() {
        RemoteImageFetcher production = new RemoteImageFetcher();
        try {
            // Java may read 2130706433 as 127.0.0.1 (not public) or as a hostname (not found): refused either way.
            assertThrows(FetchRefusal.class, () -> production.fetch("http://2130706433/", 1024, null));
        } finally {
            production.close();
        }
    }

    /**
     * Records what HttpClient 5.6.4 does with an IP-literal host: it still
     * asks the DnsResolver, so a literal is judged twice, once by the
     * fetcher's own check before the request and once by the resolver. Either
     * answer is safe, because the fetcher's check comes first; if an upgrade
     * changes this, only this record of the client's behaviour is stale.
     */
    @Test
    void theClientAlsoAsksTheResolverAboutAnIpLiteralHost() throws Exception {
        AtomicInteger judged = new AtomicInteger();
        RemoteImageFetcher counting = new RemoteImageFetcher(new RemoteImageFetcher.Policy(a -> {
            judged.incrementAndGet();
            return true;
        }, true, Duration.ofSeconds(2), Duration.ofSeconds(2), 3));
        try {
            serve("/counted", 200, "image/jpeg", JPEG);
            counting.fetch(url("/counted"), 1024, null);
            assertEquals(2, judged.get());
        } finally {
            counting.close();
        }
    }

    @Test
    void aHostIsRefusedWhenAnyOfItsAddressesIsNotPublic() throws Exception {
        DnsResolver checking = new RemoteImageFetcher.CheckingResolver(fixed(
                InetAddress.getByName("93.184.215.14"), InetAddress.getByName("10.0.0.5")), PublicAddresses::isPublic);
        assertThrows(RemoteImageFetcher.NotPublicException.class, () -> checking.resolve("mixed.example"));
        assertThrows(RemoteImageFetcher.NotPublicException.class, () -> checking.resolve("mixed.example", 443));
    }

    @Test
    void aHostWhoseAddressesAreAllPublicResolves() throws Exception {
        InetAddress one = InetAddress.getByName("93.184.215.14");
        InetAddress two = InetAddress.getByName("2606:4700:4700::1111");
        DnsResolver checking = new RemoteImageFetcher.CheckingResolver(fixed(one, two), PublicAddresses::isPublic);
        assertArrayEquals(new InetAddress[] {one, two}, checking.resolve("public.example"));
        assertEquals(List.of(new InetSocketAddress(one, 443), new InetSocketAddress(two, 443)),
                checking.resolve("public.example", 443));
        assertEquals("canonical.public.example", checking.resolveCanonicalHostname("public.example"));
    }

    /** A delegate that answers nothing must not become an unresolved address the client then connects to. */
    @Test
    void aResolverThatAnswersNothingIsNotFound() {
        DnsResolver checking = new RemoteImageFetcher.CheckingResolver(fixed((InetAddress[]) null), a -> true);
        DnsResolver empty = new RemoteImageFetcher.CheckingResolver(fixed(), a -> true);
        assertThrows(UnknownHostException.class, () -> checking.resolve("nothing.example"));
        assertThrows(UnknownHostException.class, () -> checking.resolve("nothing.example", 443));
        assertThrows(UnknownHostException.class, () -> empty.resolve("nothing.example"));
        assertThrows(UnknownHostException.class, () -> empty.resolve("nothing.example", 443));
    }

    private static DnsResolver fixed(InetAddress... addresses) {
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) {
                return addresses;
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return "canonical." + host;
            }
        };
    }

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.US_ASCII);

    /** Reads a fetched file's bytes back and deletes it, as the import does once it has stored them. */
    private static byte[] bytesOf(FetchedFile file) throws IOException {
        try (file) {
            return Files.readAllBytes(file.path());
        }
    }

    private FetchedFile media(String path, long max, String name) throws FetchRefusal {
        return fetcher.fetchMedia(url(path), max, max, name);
    }

    @Test
    void fetchMediaReturnsAPdfWithItsSniffedType() throws Exception {
        // The header lies; the bytes decide.
        serve("/docs/guide", 200, "text/plain", PDF);
        FetchedFile file = media("/docs/guide?dl=1", 1024, null);
        assertEquals("application/pdf", file.contentType());
        assertEquals("guide.pdf", file.fileName());
        assertEquals(PDF.length, file.size());
        assertArrayEquals(PDF, bytesOf(file));
    }

    @Test
    void aPdfSignatureWithinTheFirstKilobyteIsEnoughAndLaterIsNot() throws Exception {
        byte[] lead = new byte[900];
        byte[] early = concat(lead, PDF);
        byte[] late = concat(new byte[1100], PDF);
        serve("/early.bin", 200, "application/octet-stream", early);
        serve("/late.bin", 200, "application/octet-stream", late);
        try (FetchedFile pdf = media("/early.bin", 4096, null)) {
            assertEquals("application/pdf", pdf.contentType());
            assertEquals("early.pdf", pdf.fileName());
        }
        try (FetchedFile unsniffed = media("/late.bin", 4096, null)) {
            assertNull(unsniffed.contentType(), "a signature past the window is not a PDF, and octet-stream says nothing");
            assertEquals("late.bin", unsniffed.fileName());
        }
    }

    @Test
    void fetchMediaSniffsAnImageAndNamesItFromTheBytes() throws Exception {
        serve("/photo.jpeg", 200, "text/plain", PNG);
        try (FetchedFile file = media("/photo.jpeg", 1024, null)) {
            assertEquals("image/png", file.contentType());
            assertEquals("photo.png", file.fileName());
        }
    }

    @Test
    void fetchMediaUsesTheResponseTypeForANonSniffableBody() throws Exception {
        byte[] doc = "PK\u0003\u0004 not sniffable".getBytes(StandardCharsets.ISO_8859_1);
        serve("/report", 200, "Application/Vnd.OpenXML; charset=binary", doc);
        try (FetchedFile file = fetcher.fetchMedia(url("/report.docx"), 1024, 1024, "Quarterly report")) {
            assertEquals("application/vnd.openxml", file.contentType());
            assertEquals("Quarterly-report.docx", file.fileName(), "no sniffed type: the URL path's extension");
        }
    }

    @Test
    void fetchMediaFallsBackToTheExtensionWhenTheHeaderIsAbsentOrGeneric() throws Exception {
        byte[] text = "a,b\n1,2\n".getBytes(StandardCharsets.US_ASCII);
        serve("/data.txt", 200, "application/octet-stream", text);
        try (FetchedFile file = media("/data.txt", 1024, null)) {
            assertEquals("text/plain", file.contentType());
            assertEquals("data.txt", file.fileName());
        }
        serve("/noext", 200, "application/octet-stream", text);
        try (FetchedFile none = media("/noext", 1024, null)) {
            assertEquals("noext", none.fileName(), "no sniffed type and no extension: none");
        }
    }

    @Test
    void fetchMediaAsksForAnyType() throws Exception {
        AtomicReference<Headers> seen = new AtomicReference<>();
        server.createContext("/who", exchange -> {
            seen.set(exchange.getRequestHeaders());
            exchange.sendResponseHeaders(200, PDF.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(PDF);
            }
        });
        media("/who", 1024, null).close();
        assertEquals("*/*", seen.get().getFirst("Accept"));
        assertNull(seen.get().getFirst("Accept-Encoding"));
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** The entry points, so every network rule is pinned against each. */
    enum Entry {
        IMAGE {
            @Override
            void fetch(RemoteImageFetcher f, String url, long max) throws FetchRefusal {
                f.fetch(url, max, null);
            }
        },
        MEDIA {
            @Override
            void fetch(RemoteImageFetcher f, String url, long max) throws FetchRefusal {
                f.fetchMedia(url, max, max, null).close();
            }
        };

        abstract void fetch(RemoteImageFetcher f, String url, long max) throws FetchRefusal;

        String refusal(RemoteImageFetcher f, String url, long max) {
            return assertThrows(FetchRefusal.class, () -> fetch(f, url, max)).getMessage();
        }
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    void everyNetworkRuleHoldsForEveryEntryPoint(Entry entry) {
        // A redirect to a refused address, and a redirect that never ends.
        RemoteImageFetcher strict = new RemoteImageFetcher(new RemoteImageFetcher.Policy(
                a -> "127.0.0.1".equals(a.getHostAddress()), true, Duration.ofSeconds(2), Duration.ofSeconds(2), 3));
        try {
            redirect("/to-metadata", "http://169.254.169.254/latest/meta-data/");
            assertEquals(NOT_PUBLIC, entry.refusal(strict, url("/to-metadata"), 1024));
        } finally {
            strict.close();
        }
        serve("/final", 200, "image/jpeg", JPEG);
        redirect("/r1", "/final");
        redirect("/r2", "/r1");
        redirect("/r3", "/r2");
        redirect("/r4", "/r3");
        assertTrue(entry.refusal(fetcher, url("/r4"), 1024).startsWith("The server redirected more than 3 times"));
        redirect("/loop", "/loop");
        assertTrue(entry.refusal(fetcher, url("/loop"), 1024).startsWith("The server redirected more than 3 times"));
        redirect("/to-ftp", "ftp://example.com/a.jpg");
        assertEquals("Only http and https URLs are fetched.", entry.refusal(fetcher, url("/to-ftp"), 1024));

        // The size cap, with and without a Content-Length.
        serve("/big", 200, "application/pdf", new byte[2048]);
        server.createContext("/chunked", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(PDF);
                out.write(new byte[4096]);
            }
        });
        assertTrue(entry.refusal(fetcher, url("/big"), 1024).startsWith("Larger than this site's"));
        assertTrue(entry.refusal(fetcher, url("/chunked"), 1024).startsWith("Larger than this site's"));

        // The whole-fetch deadline.
        server.createContext("/stall", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            out.write(JPEG);
            out.flush();
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        RemoteImageFetcher quick = new RemoteImageFetcher(new RemoteImageFetcher.Policy(
                a -> true, true, Duration.ofSeconds(1), Duration.ofMillis(500), 3));
        try {
            assertEquals("The server took too long.", entry.refusal(quick, url("/stall"), 1 << 20));
        } finally {
            quick.close();
        }
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    void theProductionPolicyRefusesInternalAddressesForEveryEntryPoint(Entry entry) {
        RemoteImageFetcher production = new RemoteImageFetcher();
        try {
            for (String url : new String[] {"http://127.0.0.1/a.pdf", "http://10.0.0.5/a.pdf",
                "http://169.254.169.254/a.pdf", "http://192.168.1.1/a.pdf", "http://[::1]/a.pdf",
                "http://localhost:8080/a.pdf", "http://127.0.0.1:8084/a.pdf"}) {
                String detail = entry.refusal(production, url, 1024);
                assertTrue(NOT_PUBLIC.equals(detail) || detail.startsWith("Only ports"), url + ": " + detail);
            }
            assertEquals("A URL with a user name or password is not fetched.",
                    entry.refusal(production, "http://u:p@example.com/a.pdf", 1024));
        } finally {
            production.close();
        }
    }

    // -- fetchMedia: video, audio and captions, streamed to a private temp file -----------------------

    private static final long MB = 1L << 20;

    /** {@code latin1}'s bytes, then zeros up to {@code length}. */
    private static byte[] lead(String latin1, int length) {
        byte[] head = latin1.getBytes(StandardCharsets.ISO_8859_1);
        return Arrays.copyOf(head, Math.max(length, head.length));
    }

    /** Leading bytes the import recognises, each with the type and extension it must be stored under. */
    enum Av {
        MP4(lead("\0\0\0\u0018ftypisom\0\0\u0002\0isomiso2", 256), "video/mp4", "mp4"),
        QUICKTIME_BRAND(lead("\0\0\0\u0014ftypqt  \0\0\0\0", 256), "video/mp4", "mp4"),
        M4A(lead("\0\0\0 ftypM4A \0\0\0\0M4A mp42isom", 256), "audio/mp4", "m4a"),
        M4B(lead("\0\0\0 ftypM4B \0\0\0\0M4B mp42isom", 256), "audio/mp4", "m4a"),
        WEBM(lead("\u001AEß£\u0001\0\0\0", 256), "video/webm", "webm"),
        MP3_ID3(lead("ID3\u0004\0\0\0\0\u0001\u0002", 256), "audio/mpeg", "mp3"),
        MP3_FRAME(lead("ÿû\u0090d", 256), "audio/mpeg", "mp3"),
        OGG(lead("OggS\0\u0002", 256), "audio/ogg", "ogg"),
        VTT("WEBVTT\n\n00:00.000 --> 00:01.000\nHello\n".getBytes(StandardCharsets.UTF_8), "text/vtt", "vtt"),
        VTT_WITH_BOM("﻿WEBVTT Title\n\n00:00.000 --> 00:01.000\nHi\n".getBytes(StandardCharsets.UTF_8),
                "text/vtt", "vtt");

        final byte[] bytes;
        final String contentType;
        final String extension;

        Av(byte[] bytes, String contentType, String extension) {
            this.bytes = bytes;
            this.contentType = contentType;
            this.extension = extension;
        }

        /** The signature followed by zeros up to {@code length}: a body of that size the import still recognises. */
        byte[] sized(int length) {
            return Arrays.copyOf(bytes, length);
        }
    }

    private String mediaRefusal(RemoteImageFetcher f, String url, long fileMax, long avMax) {
        return assertThrows(FetchRefusal.class, () -> f.fetchMedia(url, fileMax, avMax, null).close()).getMessage();
    }

    /** No Content-Length: only the bytes counted while streaming can stop the body. */
    private void chunked(String path, String contentType, byte[] body) {
        server.createContext(path, exchange -> {
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
    }

    /** The regular files left under the fetcher's temp root. */
    private List<Path> spooled() throws IOException {
        try (Stream<Path> files = Files.walk(spool)) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    /**
     * One connection answered with exactly {@code head} and {@code body} as written, then closed: framing the
     * JDK's server will not produce (a Content-Length that lies, a body delimited by the close).
     */
    private static int rawServer(String head, byte[] body) throws IOException {
        ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            try (listener; Socket socket = listener.accept()) {
                InputStream in = socket.getInputStream();
                int matched = 0;
                while (matched < 4) {
                    int b = in.read();
                    if (b == -1) {
                        break;
                    }
                    matched = b == "\r\n\r\n".charAt(matched) ? matched + 1 : (b == '\r' ? 1 : 0);
                }
                OutputStream out = socket.getOutputStream();
                out.write(head.getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
            } catch (IOException e) {
                // the client hung up first: nothing to answer
            }
        }, "raw-http");
        thread.setDaemon(true);
        thread.start();
        return listener.getLocalPort();
    }

    @ParameterizedTest
    @EnumSource(Av.class)
    void importsMp4WebmMp3M4aOggAndVttByBytes(Av av) throws Exception {
        // The header and the URL's extension both lie; the bytes decide.
        serve("/clip.pdf", 200, "application/pdf", av.bytes);
        try (FetchedFile file = fetcher.fetchMedia(url("/clip.pdf"), 1024, 1024, null)) {
            assertEquals(av.contentType, file.contentType());
            assertEquals("clip." + av.extension, file.fileName());
            assertEquals(av.contentType, MediaKinds.canonicalType(file.contentType(), file.fileName()));
            assertEquals(av.bytes.length, file.size());
            assertArrayEquals(av.bytes, Files.readAllBytes(file.path()));
        }
    }

    /**
     * A page served as video is not stored as video: its claimed type and its .mp4 are both dropped, so
     * nothing downstream can read it as video either. Under its own extension it is judged by the upload
     * rules' forbidden list as before.
     */
    @Test
    void htmlClaimingVideoIsRefused() throws Exception {
        byte[] html = "<!doctype html><script>alert(1)</script>".getBytes(StandardCharsets.US_ASCII);
        serve("/clip.mp4", 200, "video/mp4", html);
        serve("/page.html", 200, "video/mp4", html);
        try (FetchedFile clip = fetcher.fetchMedia(url("/clip.mp4"), MB, 2 * MB, null)) {
            assertNull(clip.contentType());
            assertEquals("clip", clip.fileName());
            assertEquals(MediaKinds.Kind.NONE, MediaKinds.kindOf(clip.contentType(), clip.fileName()));
        }
        try (FetchedFile page = fetcher.fetchMedia(url("/page.html"), MB, 2 * MB, null)) {
            assertEquals("text/html", page.contentType());
            assertEquals("page.html", page.fileName());
        }
        // Nor does it get the video limit.
        serve("/big.mp4", 200, "video/mp4", lead("<!doctype html>", (int) (MB + MB / 2)));
        assertEquals("Larger than this site's 1.00 MB per-file limit.",
                mediaRefusal(fetcher, url("/big.mp4"), MB, 2 * MB));
    }

    @Test
    void exeNamedMp4IsNotRecognised() throws Exception {
        serve("/setup.mp4", 200, "application/octet-stream", lead("MZ\u0090\0\u0003", 512));
        try (FetchedFile file = fetcher.fetchMedia(url("/setup.mp4"), MB, 2 * MB, null)) {
            assertEquals(MediaKinds.Kind.NONE, MediaKinds.kindOf(file.contentType(), file.fileName()));
            assertEquals("setup", file.fileName());
        }
        chunked("/big-setup.mp4", "video/mp4", lead("MZ\u0090\0\u0003", (int) (MB + MB / 2)));
        assertEquals("Larger than this site's 1.00 MB per-file limit.",
                mediaRefusal(fetcher, url("/big-setup.mp4"), MB, 2 * MB));
    }

    /** Captions claimed by header or name but not by their first line are not captions. */
    @Test
    void aVttClaimNotBorneOutByTheBytesIsDropped() throws Exception {
        serve("/subs.vtt", 200, "text/vtt", "1\n00:00:01,000 --> 00:00:02,000\nHi\n".getBytes(StandardCharsets.UTF_8));
        try (FetchedFile file = fetcher.fetchMedia(url("/subs.vtt"), MB, 2 * MB, null)) {
            assertNull(file.contentType());
            assertEquals("subs", file.fileName());
        }
    }

    @Test
    void oversizeAvIsRefusedAtTheFirstByteOver() throws Exception {
        chunked("/exact.mp4", "video/mp4", Av.MP4.sized((int) MB));
        chunked("/over.mp4", "video/mp4", Av.MP4.sized((int) MB + 1));
        try (FetchedFile exact = fetcher.fetchMedia(url("/exact.mp4"), 1024, MB, null)) {
            assertEquals(MB, exact.size());
        }
        assertEquals("Larger than this site's 1.00 MB per-file limit.",
                mediaRefusal(fetcher, url("/over.mp4"), 1024, MB));

        // An endless body is abandoned at the cap, long before the deadline; so is a declared length over it,
        // before a byte of the body is read (this server never sends one).
        server.createContext("/endless.mp4", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            byte[] chunk = new byte[64 * 1024];
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(Av.MP4.bytes);
                while (!Thread.currentThread().isInterrupted()) {
                    out.write(chunk);
                }
            }
        });
        server.createContext("/declared.mp4", exchange -> {
            exchange.sendResponseHeaders(200, 10 * MB);
            exchange.getResponseBody().flush(); // the headers go now; the body never does
            pause(Duration.ofSeconds(10));
            exchange.close();
        });
        RemoteImageFetcher patient = new RemoteImageFetcher(permissive(Duration.ofSeconds(30)), spool);
        try {
            for (String path : new String[] {"/endless.mp4", "/declared.mp4"}) {
                long started = System.nanoTime();
                assertEquals("Larger than this site's 1.00 MB per-file limit.",
                        mediaRefusal(patient, url(path), 1024, MB), path);
                assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 5000, path);
            }
        } finally {
            patient.close();
        }
        assertEquals(List.of(), spooled());
    }

    /** The limit follows the bytes: a PDF or captions the size of a video get the file limit, the video passes. */
    @Test
    void nonAvOversizeUsesTheFileLimit() throws Exception {
        int size = (int) (MB + MB / 2);
        serve("/guide.pdf", 200, "application/pdf", lead("%PDF-1.7\n", size));
        chunked("/guide-chunked.pdf", "application/pdf", lead("%PDF-1.7\n", size));
        chunked("/subs.vtt", "text/vtt", Av.VTT.sized(size));
        serve("/clip.mp4", 200, "video/mp4", Av.MP4.sized(size));
        for (String path : new String[] {"/guide.pdf", "/guide-chunked.pdf", "/subs.vtt"}) {
            assertEquals("Larger than this site's 1.00 MB per-file limit.",
                    mediaRefusal(fetcher, url(path), MB, 2 * MB), path);
        }
        try (FetchedFile video = fetcher.fetchMedia(url("/clip.mp4"), MB, 2 * MB, null)) {
            assertEquals(size, video.size());
            assertEquals("video/mp4", video.contentType());
        }
    }

    /**
     * The client reads a Content-Length body to that length and no further, so a header that lies low
     * truncates the body rather than letting more through; a body delimited only by the connection closing
     * is counted like any other.
     */
    @Test
    void contentLengthLiesLowStillCapped() throws Exception {
        int lying = rawServer("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: 64\r\n"
                + "Connection: close\r\n\r\n", Av.MP4.sized((int) MB));
        try (FetchedFile file = fetcher.fetchMedia("http://127.0.0.1:" + lying + "/clip.mp4", 1024, 4096, null)) {
            assertEquals(64, file.size());
            assertEquals(64, Files.size(file.path()));
        }
        int unframed = rawServer("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nConnection: close\r\n\r\n",
                Av.MP4.sized(8192));
        assertEquals("Larger than this site's 0.00 MB per-file limit.",
                mediaRefusal(fetcher, "http://127.0.0.1:" + unframed + "/clip.mp4", 1024, 4096));
        assertEquals(List.of(), spooled());
    }

    @Test
    void slowBodyHitsTheDeadline() throws Exception {
        server.createContext("/trickle.mp4", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(Av.MP4.bytes);
                out.flush();
                for (int i = 0; i < 40; i++) {
                    Thread.sleep(150);
                    out.write(0);
                    out.flush();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        RemoteImageFetcher deadlined = new RemoteImageFetcher(permissive(Duration.ofSeconds(1)), spool);
        try {
            long started = System.nanoTime();
            assertEquals("The server took too long.", mediaRefusal(deadlined, url("/trickle.mp4"), MB, MB));
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 4000);
        } finally {
            deadlined.close();
        }
        assertEquals(List.of(), spooled());
    }

    // -- the deadline: longer for video and audio, scaled to their limit; 30 s for everything else ---------

    /**
     * Production: a video or audio import may take 30 s plus its limit at 1 MiB/s (a conservative 8 Mbit/s),
     * at most 90 s whatever the limit, so the whole fetch ends inside the Cloudflare tunnel's 100 s request
     * limit and the client never sees a 524 while the server goes on storing. The 90 MB default gets the
     * full 90 s (30 s plus 85 s, capped); a 40 MB limit 70 s. Images and documents keep the 30 s.
     */
    @Test
    void theAvDeadlineScalesWithTheLimitAndIsCappedUnderTheTunnelsLimit() {
        RemoteImageFetcher.Policy production = RemoteImageFetcher.Policy.PRODUCTION;
        assertEquals(Duration.ofSeconds(30), production.deadline());
        assertEquals(Duration.ofSeconds(90), production.avDeadline(90 * MB));
        assertEquals(Duration.ofSeconds(70), production.avDeadline(40 * MB));
        assertEquals(Duration.ofSeconds(30), production.avDeadline(0));
        assertEquals(Duration.ofSeconds(90), production.avDeadline(1_000_000_000L));
        assertEquals(Duration.ofSeconds(90), production.avDeadline(Long.MAX_VALUE));
        assertTrue(production.avDeadline(Long.MAX_VALUE).compareTo(Duration.ofSeconds(100)) < 0,
                "under the tunnel's 100 s");
    }

    /** A first 4,096 bytes at once, then one byte every 200 ms, {@code drips} times: a body that arrives slowly. */
    private void trickle(String path, byte[] head, int drips) {
        server.createContext(path, exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(head);
                out.flush();
                for (int i = 0; i < drips; i++) {
                    Thread.sleep(200);
                    out.write(0);
                    out.flush();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException gone) {
                // the fetcher hung up: what a deadline does
            }
        });
    }

    /** A 1 s deadline, and video and audio at 512 KiB/s: a 1 MiB limit gives them 3 s. */
    private RemoteImageFetcher patientWithAv() {
        return new RemoteImageFetcher(new RemoteImageFetcher.Policy(a -> true, true, Duration.ofSeconds(2),
                Duration.ofSeconds(1), 3, MB / 2, Duration.ofSeconds(10)), spool);
    }

    @Test
    void anAvImportMayOutlastTheFileDeadline() throws Exception {
        trickle("/slow.mp4", Av.MP4.sized(4096), 8);
        RemoteImageFetcher av = patientWithAv();
        try (FetchedFile file = av.fetchMedia(url("/slow.mp4"), MB, MB, null)) {
            assertEquals("video/mp4", file.contentType());
            assertEquals(4096 + 8, file.size());
        } finally {
            av.close();
        }
        assertEquals(List.of(), spooled());
    }

    @Test
    void aDocumentImportKeepsTheFileDeadline() throws Exception {
        trickle("/slow.pdf", lead("%PDF-1.7\n", 4096), 8);
        RemoteImageFetcher av = patientWithAv();
        try {
            long started = System.nanoTime();
            assertEquals("The server took too long.", mediaRefusal(av, url("/slow.pdf"), MB, MB));
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 1500);
        } finally {
            av.close();
        }
        assertEquals(List.of(), spooled());
    }

    @Test
    void anAvImportStillHasADeadline() throws Exception {
        trickle("/endless.mp4", Av.MP4.sized(4096), 40);
        RemoteImageFetcher av = patientWithAv();
        try {
            long started = System.nanoTime();
            assertEquals("The server took too long.", mediaRefusal(av, url("/endless.mp4"), MB, MB));
            long took = Duration.ofNanos(System.nanoTime() - started).toMillis();
            assertTrue(took >= 2500 && took < 4500, took + " ms");
        } finally {
            av.close();
        }
        assertEquals(List.of(), spooled());
    }

    @Test
    void tempFileIsDeletedOnEveryExit() throws Exception {
        // Success, then close (twice is harmless).
        serve("/ok.mp4", 200, "video/mp4", Av.MP4.bytes);
        FetchedFile ok = fetcher.fetchMedia(url("/ok.mp4"), 1024, 1024, null);
        assertTrue(Files.isRegularFile(ok.path()));
        assertTrue(ok.path().startsWith(spool), ok.path().toString());
        ok.close();
        ok.close();
        assertFalse(Files.exists(ok.path()));
        assertEquals(List.of(), spooled());

        // Refused over the cap, part of the body already on disk.
        chunked("/over.mp4", "video/mp4", Av.MP4.sized(8192));
        assertTrue(mediaRefusal(fetcher, url("/over.mp4"), 1024, 6000).startsWith("Larger than"));
        assertEquals(List.of(), spooled());

        // Cancelled by the deadline mid-body.
        server.createContext("/stall.mp4", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            out.write(Av.MP4.sized(6000));
            out.flush();
            pause(Duration.ofSeconds(10));
            exchange.close();
        });
        RemoteImageFetcher quick = new RemoteImageFetcher(new RemoteImageFetcher.Policy(
                a -> true, true, Duration.ofSeconds(1), Duration.ofMillis(500), 3), spool);
        try {
            assertEquals("The server took too long.", mediaRefusal(quick, url("/stall.mp4"), MB, MB));
        } finally {
            quick.close();
        }
        assertEquals(List.of(), spooled());

        // The connection drops mid-body: fewer bytes than the Content-Length promised.
        int cut = rawServer("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: 100000\r\n\r\n",
                Av.MP4.sized(6000));
        assertEquals("The server could not be reached.",
                mediaRefusal(fetcher, "http://127.0.0.1:" + cut + "/cut.mp4", MB, MB));
        assertEquals(List.of(), spooled());
    }

    /** The temp file sits in a directory only this process's user can enter, named by the fetcher, not the URL. */
    @Test
    void theTempFileIsPrivateAndItsDirectoryGoesWithTheFetcher() throws Exception {
        serve("/holiday-clip.mp4", 200, "video/mp4", Av.MP4.bytes);
        try (FetchedFile file = fetcher.fetchMedia(url("/holiday-clip.mp4"), 1024, 1024, null)) {
            Path dir = file.path().getParent();
            assertEquals(spool, dir.getParent());
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir)));
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.path())));
            assertFalse(file.path().getFileName().toString().contains("holiday"), file.path().toString());
            assertFalse(dir.getFileName().toString().contains("holiday"), dir.toString());
        }
        fetcher.close();
        try (Stream<Path> left = Files.list(spool)) {
            assertEquals(List.of(), left.toList());
        }
    }

    /**
     * Pinned by allocation, not by heap size: HotSpot counts the bytes each thread allocates, and the
     * classic client reads the body on the calling thread. A 16 MB body read into a byte array allocates at
     * least 16 MB there (twice that as a ByteArrayOutputStream grows); streamed to disk through one reused
     * buffer it allocates a small fraction. A warm-up fetch first keeps class loading out of the count.
     */
    @Test
    void tempFileUsedAndNoBodySizedArray() throws Exception {
        int size = 16 * (int) MB;
        serve("/warm.mp4", 200, "video/mp4", Av.MP4.bytes);
        serve("/big.mp4", 200, "video/mp4", Av.MP4.sized(size));
        fetcher.fetchMedia(url("/warm.mp4"), 1024, size, null).close();
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        FetchedFile file = fetcher.fetchMedia(url("/big.mp4"), 1024, size, null);
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        try (file) {
            assertTrue(Files.isRegularFile(file.path()));
            assertEquals(size, Files.size(file.path()));
            assertEquals(size, file.size());
            assertTrue(allocated < size / 4, "allocated " + allocated + " bytes for a " + size + "-byte body");
        }
    }

    @Test
    void hashMatchesTheBytes() throws Exception {
        byte[] body = Av.OGG.sized(10_000);
        for (int i = 6; i < body.length; i++) {
            body[i] = (byte) (i * 31);
        }
        serve("/song.ogg", 200, "audio/ogg", body);
        try (FetchedFile file = fetcher.fetchMedia(url("/song.ogg"), MB, MB, null)) {
            assertEquals(ContentHashes.sha256Hex(body), file.sha256Hex());
            try (InputStream in = Files.newInputStream(file.path())) {
                assertEquals(file.sha256Hex(), ContentHashes.sha256Hex(in));
            }
        }
    }

    /** An empty 200 still yields a file (of no bytes), which the upload rules then refuse as empty. */
    @Test
    void anEmptyBodyIsAnEmptyFile() throws Exception {
        serve("/empty.mp4", 200, "video/mp4", new byte[0]);
        try (FetchedFile file = fetcher.fetchMedia(url("/empty.mp4"), MB, MB, null)) {
            assertEquals(0, file.size());
            assertEquals(0, Files.size(file.path()));
            assertEquals("empty", file.fileName());
        }
    }

    /** HEIF and AVIF images are ISO boxes too; their brands are images, never video. */
    @Test
    void anAvifOrHeicIsNotTakenForVideo() throws Exception {
        serve("/pic.avif", 200, "image/avif", lead("\0\0\0\u001Cftypavif\0\0\0\0avifmif1", 256));
        try (FetchedFile file = fetcher.fetchMedia(url("/pic.avif"), MB, 2 * MB, null)) {
            assertEquals("image/avif", file.contentType());
            assertEquals("pic.avif", file.fileName());
        }
    }
}
