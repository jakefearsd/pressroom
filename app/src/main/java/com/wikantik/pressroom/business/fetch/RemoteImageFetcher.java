package com.wikantik.pressroom.business.fetch;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.io.HttpClientConnectionOperator;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.URIScheme;
import org.apache.hc.core5.http.config.RegistryBuilder;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.io.Closer;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.net.InetAddressUtils;
import org.apache.hc.core5.util.Timeout;
import com.wikantik.pressroom.business.ContentHashes;
import com.wikantik.pressroom.business.MediaKinds;
import com.wikantik.pressroom.util.Utilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Fetches one image (or, with {@link #fetchMedia}, one file of any type) from a public URL for {@code media
 * import}. Pressroom runs
 * inside a home network, so the fetcher must never become a way to reach it:
 * every address it connects to is checked (the client's own DnsResolver
 * refuses a host when ANY of its addresses is not public, and the connection
 * then goes to an address that passed), IP-literal hosts are checked before
 * the request, redirects are followed here and re-checked, and no proxy is
 * used. There is no property, profile or flag that loosens this. Only the
 * package-private constructor takes another {@link Policy}, for tests that
 * need a local server.
 */
@Component
public class RemoteImageFetcher implements AutoCloseable {

    /**
     * What a fetch may do. {@link #PRODUCTION} is the only policy outside tests.
     *
     * <p>{@code deadline} bounds a whole fetch (every redirect and the body) of an image or a document, and
     * any one read. A video or audio file is larger: its import may take {@link #avDeadline}, the deadline
     * plus its limit at {@code avBytesPerSecond}, at most {@code avDeadlineCap}. Production reckons with
     * 1 MiB/s (8 Mbit/s, a fraction of a home line's download and far below any host that serves video), and
     * caps the whole fetch at 90 s: the Cloudflare tunnel in front of the site ends a request at 100 s, and
     * an import that outlasted it would answer the client 524 while the server went on to store the file.
     * The 90 MB default therefore gets the full 90 s (its 115 s at 1 MiB/s, capped); a source slower than
     * about 1 MB/s cannot deliver a file that large in time, and the LAN upload is the way in for it.
     *
     * <p>A document import is decided by its first bytes like any file, so until they arrive (a stalled
     * redirect chain, a slow first byte) it runs on the video and audio allowance; once they show a
     * document, the request's alarm is brought forward to {@code deadline} from the fetch's start. So a
     * document import takes at most {@code deadline} when its body has started in time, and never more than
     * {@link #avDeadline} in any case.
     */
    record Policy(Predicate<InetAddress> addresses, boolean anyPort, Duration connectTimeout,
                  Duration deadline, int maxRedirects, long avBytesPerSecond, Duration avDeadlineCap) {
        static final Policy PRODUCTION = new Policy(PublicAddresses::isPublic, false,
                Duration.ofSeconds(5), Duration.ofSeconds(30), 3);

        /** A policy with production's video and audio allowance: 1 MiB/s, at most 90 s. */
        Policy(Predicate<InetAddress> addresses, boolean anyPort, Duration connectTimeout, Duration deadline,
                int maxRedirects) {
            this(addresses, anyPort, connectTimeout, deadline, maxRedirects, 1L << 20, Duration.ofSeconds(90));
        }

        /** The whole-fetch deadline of a video or audio import whose limit is {@code avMaxBytes}. */
        Duration avDeadline(long avMaxBytes) {
            Duration cap = avDeadlineCap.compareTo(deadline) > 0 ? avDeadlineCap : deadline;
            long seconds = Math.max(0, avMaxBytes) / avBytesPerSecond;
            return seconds >= cap.minus(deadline).toSeconds() ? cap : deadline.plusSeconds(seconds);
        }
    }

    static final String NOT_PUBLIC = "That address is not on the public internet.";
    private static final String IMAGE_ACCEPT = "image/jpeg, image/png, image/gif, image/webp";
    private static final String PDF = "application/pdf";
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final int PDF_WINDOW = 1024;
    static final String NOT_AN_IMAGE = "Not a JPEG, PNG, GIF or WebP image.";
    static final String TOO_SLOW = "The server took too long.";
    private static final String NOT_A_URL = "That is not a valid http or https URL.";
    private static final int MAX_NAME = 100;
    private static final Pattern EXTENSION = Pattern.compile("\\.[A-Za-z0-9]{1,5}$");
    private static final Pattern UNSAFE = Pattern.compile("[^A-Za-z0-9._-]+");
    private static final Pattern LOOSE_ENDS = Pattern.compile("^[-.]+|[-.]+$");
    /** How much of a file's start is read before its kind, and so its limit, is decided. */
    private static final int SNIFF_WINDOW = 4096;
    private static final int COPY_BUFFER = 8192;
    private static final String SPOOL_PREFIX = "pressroom-import-";
    // POSIX only, deliberately: on a file system without owner-only permissions the directory is not made
    // at all, rather than made readable to other users.
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
    private static final Logger LOG = LoggerFactory.getLogger(RemoteImageFetcher.class);

    private final Policy policy;
    private final CloseableHttpClient client;
    private final ScheduledExecutorService deadlines;
    /** Where the private temp directory is made; null for the JVM's temp directory. */
    private final Path spoolRoot;
    /** The private temp directory fetched files stream into; made on first use, removed on close. */
    private Path spool;

    public RemoteImageFetcher() {
        this(Policy.PRODUCTION);
    }

    RemoteImageFetcher(Policy policy) {
        this(policy, null);
    }

    RemoteImageFetcher(Policy policy, Path spoolRoot) {
        this.policy = policy;
        this.spoolRoot = spoolRoot;
        // No useSystemProperties(), here or on the connection manager: that is what would pick up a JVM proxy.
        this.client = HttpClients.custom()
                .setConnectionManager(connections(policy))
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableContentCompression()
                .disableCookieManagement()
                .disableAuthCaching()
                .setUserAgent("Pressroom/" + version())
                .build();
        this.deadlines = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "pressroom-image-fetch-deadline");
            t.setDaemon(true);
            return t;
        });
    }

    /** Connections that resolve through the policy's check and open direct sockets; the client owns them. */
    private static PoolingHttpClientConnectionManager connections(Policy policy) {
        return new DirectConnectionsBuilder()
                .setDnsResolver(new CheckingResolver(SystemDefaultDnsResolver.INSTANCE, policy.addresses()))
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(policy.connectTimeout()))
                        .setSocketTimeout(Timeout.of(policy.deadline()))
                        .build())
                // Also bounds the TLS handshake, which runs before the socket timeout above applies.
                .setDefaultSocketConfig(SocketConfig.custom().setSoTimeout(Timeout.of(policy.deadline())).build())
                .build();
    }

    public FetchedImage fetch(String rawUrl, long maxBytes, String preferredName) throws FetchRefusal {
        Fetched<byte[]> fetched = download(rawUrl, IMAGE_ACCEPT, policy.deadline(),
                (entity, alarm) -> readCapped(entity, maxBytes));
        ImageKind kind = ImageKind.sniff(fetched.body()).orElseThrow(() -> new FetchRefusal(NOT_AN_IMAGE));
        return new FetchedImage(fileName(preferredName, fetched.original(), kind.extension()), kind, fetched.body());
    }

    /**
     * Fetches one file of any type from a public URL into a temp file, under exactly the rules of
     * {@link #fetch}: the same address checks, redirect handling and deadline, with no relaxation. The body
     * streams to disk while it is hashed and is never held in memory. Its first 4,096 bytes decide what it
     * is ({@link AvKind}), and so its limit: {@code avMaxBytes} for video and audio, {@code fileMaxBytes}
     * for anything else, captions included. A declared length over the larger limit is refused before the
     * body, one over the limit that applies as soon as the kind is known, and the body itself at the first
     * byte over, whatever the header said; no more than that limit is ever written. The kind chooses the
     * deadline the same way: {@link Policy#avDeadline} for video and audio; for anything else the ordinary
     * one, counted from the fetch's start, once the first bytes show what it is (until then the video and
     * audio allowance runs; see {@link Policy}).
     *
     * <p>Video, audio and captions take {@link MediaKinds}' type and extension. Anything else takes the
     * sniffed type when the bytes are an image or a PDF ({@code %PDF-} within the first 1024 bytes, as
     * readers accept), else the response's {@code Content-Type} without parameters, else the one the URL's
     * extension implies, and its name's extension from the sniffed type, else the URL path's, else none;
     * but never a video, audio or caption type or extension the bytes did not bear out, so nothing
     * downstream can take it for one. What is allowed is not decided here: the upload rules do that when
     * the caller stores the file. The caller closes the result, which deletes the temp file; every failure
     * here deletes it first.
     */
    public FetchedFile fetchMedia(String rawUrl, long fileMaxBytes, long avMaxBytes, String preferredName)
            throws FetchRefusal {
        // The longer allowance of video and audio from the start; the body reader brings it back to the
        // ordinary deadline as soon as the first bytes show the file is anything else.
        long started = System.nanoTime();
        long fileDeadline = started + policy.deadline().toNanos();
        Fetched<Spooled> fetched = download(rawUrl, "*/*", policy.avDeadline(avMaxBytes),
                (entity, alarm) -> spool(entity, fileMaxBytes, avMaxBytes, alarm, fileDeadline));
        Spooled body = fetched.body();
        boolean handedOver = false;
        try {
            FetchedFile file = describe(fetched, preferredName);
            handedOver = true;
            return file;
        } finally {
            if (!handedOver) {
                deleteQuietly(body.path());
            }
        }
    }

    /** The name and type a spooled body is stored under (see {@link #fetchMedia}). */
    private static FetchedFile describe(Fetched<Spooled> fetched, String preferredName) {
        Spooled body = fetched.body();
        String name;
        String contentType;
        if (body.av().isPresent()) {
            AvKind av = body.av().get();
            name = fileName(preferredName, fetched.original(), av.extension());
            contentType = av.contentType();
        } else {
            byte[] head = body.head();
            Optional<ImageKind> image = ImageKind.sniff(head);
            boolean pdf = image.isEmpty() && isPdf(head);
            String extension = image.map(ImageKind::extension)
                    .orElse(pdf ? "pdf" : unclaimedExtension(urlExtension(fetched.original())));
            String header = headerType(fetched.contentType());
            String sniffed = image.map(ImageKind::contentType).orElse(pdf ? PDF : null);
            contentType = sniffed != null ? sniffed : unclaimedType(header);
            name = fileName(preferredName, fetched.original(), extension);
            if (contentType == null) {
                // The business tier cannot import ui.controllers.MediaUploads, whose
                // effectiveContentType does this same lookup; store applies it again anyway.
                contentType = unclaimedType(headerType(Utilities.getContentTypeFromFileName(name)));
            }
        }
        return new FetchedFile(name, contentType, body.path(), body.size(), body.sha256Hex());
    }

    /**
     * {@code extension}, unless a name with it would be stored as video, audio or captions: by {@link
     * MediaKinds}' extension table, or by the type the file name implies, as the upload path reads both.
     */
    private static String unclaimedExtension(String extension) {
        if (extension == null) {
            return null;
        }
        String name = "media." + extension;
        boolean claims = MediaKinds.kindOf(null, name) != MediaKinds.Kind.NONE
                || MediaKinds.kindOf(Utilities.getContentTypeFromFileName(name), null) != MediaKinds.Kind.NONE;
        return claims ? null : extension;
    }

    /** {@code type}, unless it is a video, audio or caption type, which only the bytes may give. */
    private static String unclaimedType(String type) {
        return type == null || MediaKinds.kindOf(type, null) != MediaKinds.Kind.NONE ? null : type;
    }

    private static boolean isPdf(byte[] body) {
        int end = Math.min(body.length, PDF_WINDOW) - PDF_MAGIC.length;
        for (int i = 0; i <= end; i++) {
            if (Arrays.equals(body, i, i + PDF_MAGIC.length, PDF_MAGIC, 0, PDF_MAGIC.length)) {
                return true;
            }
        }
        return false;
    }

    /** The header's media type without parameters, lower-cased; null for none or the generic octet-stream. */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Folds the server's Content-Type to lower case only to normalise what is stored and "
                    + "shown. It decides nothing: the upload rules judge the stored type, and the one non-ASCII "
                    + "fold onto ASCII (KELVIN SIGN to k) yields a type that is then checked under its folded "
                    + "spelling, never one that escapes a rule it would match as typed.")
    private static String headerType(String header) {
        if (header == null) {
            return null;
        }
        String type = header.substring(0, header.indexOf(';') < 0 ? header.length() : header.indexOf(';'))
                .trim().toLowerCase(Locale.ROOT);
        return type.isEmpty() || type.endsWith("/octet-stream") ? null : type;
    }

    /** The last path segment's extension, lower-cased, without the dot; null when it has none. */
    private static String urlExtension(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        Matcher m = EXTENSION.matcher(path.substring(path.lastIndexOf('/') + 1));
        return m.find() ? m.group().substring(1).toLowerCase(Locale.ROOT) : null;
    }

    /**
     * Reads a 200's body; it alone enforces the size cap, since only it knows how the body is kept. It may
     * bring the request's deadline forward once it knows what it is reading.
     */
    @FunctionalInterface
    private interface BodyReader<T> {
        T read(HttpEntity entity, Alarm alarm) throws IOException, FetchRefusal;
    }

    /**
     * One GET with redirects followed and re-checked, all within {@code allowed}; the body as {@code reader}
     * reads it, and its type.
     */
    private <T> Fetched<T> download(String rawUrl, String accept, Duration allowed, BodyReader<T> reader)
            throws FetchRefusal {
        URI original = parse(rawUrl);
        long deadline = System.nanoTime() + allowed.toNanos();
        URI uri = original;
        for (int redirects = 0; ; redirects++) {
            checkUrl(uri);
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new FetchRefusal(TOO_SLOW);
            }
            Answer<T> answer = exchange(uri, remaining, accept, reader);
            if (answer.location() == null) {
                return new Fetched<>(original, answer.body(), answer.contentType());
            }
            if (redirects == policy.maxRedirects()) {
                throw new FetchRefusal("The server redirected more than " + policy.maxRedirects() + " times.");
            }
            uri = resolveRedirect(uri, answer.location());
        }
    }

    /** One request: a redirect's target, or a 200's body as {@code reader} reads it, all within the deadline. */
    // Not try-with-resources: the response must be closed AFTER get.cancel() (see
    // the finally block), and a resource would close before that block runs.
    @SuppressWarnings("PMD.UseTryWithResources")
    @SuppressFBWarnings(
            value = "THROWS_METHOD_THROWS_RUNTIMEEXCEPTION",
            justification = "The rethrow of an unexpected runtime fault from the HTTP client, after one that "
                    + "the deadline caused has been turned into a refusal; it is not wrapped, so the "
                    + "caller sees the original.")
    private <T> Answer<T> exchange(URI uri, long remainingNanos, String accept, BodyReader<T> reader)
            throws FetchRefusal {
        HttpGet get = new HttpGet(uri);
        get.setHeader(HttpHeaders.ACCEPT, accept);
        Alarm alarm = new Alarm(get, System.nanoTime() + remainingNanos);
        ClassicHttpResponse response = null;
        try {
            response = client.executeOpen(null, get, null);
            return answer(response, reader, alarm);
        } catch (IOException e) {
            throw refusal(e, get.isCancelled());
        } catch (RuntimeException e) {
            // A deadline that passes between leasing a connection and using it
            // releases the endpoint under the client, which then throws an
            // IllegalStateException rather than an IOException.
            if (get.isCancelled()) {
                throw new FetchRefusal(TOO_SLOW, e);
            }
            throw e;
        } finally {
            alarm.silence();
            // Closing a response whose body is unread drains it for connection
            // reuse; an endless body would be read until the deadline. Cancelling
            // first drops the connection instead (a no-op once the body was read
            // to its end, when the connection is already back in the pool).
            get.cancel();
            Closer.closeQuietly(response);
        }
    }

    private static <T> Answer<T> answer(ClassicHttpResponse response, BodyReader<T> reader, Alarm alarm)
            throws IOException, FetchRefusal {
        int status = response.getCode();
        Header location = response.getFirstHeader(HttpHeaders.LOCATION);
        if (status >= 300 && status < 400 && location != null) {
            return new Answer<>(location.getValue(), null, null);
        }
        if (status != HttpStatus.SC_OK) {
            throw new FetchRefusal("The server answered " + status + ".");
        }
        Header type = response.getFirstHeader(HttpHeaders.CONTENT_TYPE);
        return new Answer<>(null, reader.read(response.getEntity(), alarm), type == null ? null : type.getValue());
    }

    /**
     * Cancels one request at its deadline: the connection is dropped, so a read in progress fails and the
     * failure is reported as {@link #TOO_SLOW}. The deadline can only be brought forward.
     */
    private final class Alarm {
        private final HttpGet get;
        private long deadlineNanos;
        private ScheduledFuture<?> ringing;

        Alarm(HttpGet get, long deadlineNanos) {
            this.get = get;
            this.deadlineNanos = deadlineNanos;
            this.ringing = schedule();
        }

        /** Rings at {@code deadline} ({@link System#nanoTime} reckoning) instead, when that is sooner. */
        synchronized void bringForwardTo(long deadline) {
            if (deadline - deadlineNanos < 0) {
                ringing.cancel(false);
                deadlineNanos = deadline;
                ringing = schedule();
            }
        }

        synchronized void silence() {
            ringing.cancel(false);
        }

        private ScheduledFuture<?> schedule() {
            return deadlines.schedule(get::cancel, Math.max(0, deadlineNanos - System.nanoTime()),
                    TimeUnit.NANOSECONDS);
        }
    }

    /**
     * The detail for a failed request. The cause chain is walked because the
     * client may wrap what the resolver threw. A timeout of any kind (the
     * socket's, the connect's, or the deadline's cancellation) is "too long".
     */
    private static FetchRefusal refusal(IOException e, boolean cancelled) {
        boolean unknownHost = false;
        boolean slow = cancelled;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof NotPublicException) {
                return new FetchRefusal(NOT_PUBLIC, e);
            }
            unknownHost |= t instanceof UnknownHostException;
            slow |= t instanceof InterruptedIOException;
        }
        if (slow) {
            return new FetchRefusal(TOO_SLOW, e);
        }
        if (unknownHost) {
            return new FetchRefusal("That host could not be found.", e);
        }
        return new FetchRefusal("The server could not be reached.", e);
    }

    private static URI parse(String rawUrl) throws FetchRefusal {
        try {
            URI uri = new URI(rawUrl == null ? "" : rawUrl.trim());
            if (!uri.isAbsolute()) {
                throw new FetchRefusal(NOT_A_URL);
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new FetchRefusal(NOT_A_URL, e);
        }
    }

    /** Scheme, host, port and user info for every hop; an IP-literal host is judged here, before any request. */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Lower-cases a java.net.URI scheme to compare it with http and https: URI "
                    + "parsing admits only ASCII letters, digits, plus, minus and dot in a scheme (RFC "
                    + "3986), so nothing else can fold onto either.")
    private void checkUrl(URI uri) throws FetchRefusal {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new FetchRefusal("Only http and https URLs are fetched.");
        }
        String host = uri.getHost();
        if (host == null) {
            throw new FetchRefusal(NOT_A_URL);
        }
        if (uri.getRawUserInfo() != null) {
            throw new FetchRefusal("A URL with a user name or password is not fetched.");
        }
        int port = uri.getPort();
        if (!policy.anyPort() && port != -1 && port != 80 && port != 443) {
            throw new FetchRefusal("Only ports 80 and 443 are fetched.");
        }
        // A bracketed host is always an IPv6 literal; getByName does no lookup for a literal.
        boolean bracketed = host.startsWith("[");
        if (bracketed || InetAddressUtils.isIPv4(host)) {
            String bare = bracketed ? host.substring(1, host.length() - 1) : host;
            try {
                if (!policy.addresses().test(InetAddress.getByName(bare))) {
                    throw new FetchRefusal(NOT_PUBLIC);
                }
            } catch (UnknownHostException e) {
                throw new FetchRefusal(NOT_PUBLIC, e);
            }
        }
    }

    private static URI resolveRedirect(URI from, String location) throws FetchRefusal {
        try {
            return from.resolve(new URI(location.trim()));
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new FetchRefusal("The server sent an invalid redirect.", e);
        }
    }

    /** Reads at most maxBytes, refusing at the first byte over, whatever Content-Length claimed. */
    private static byte[] readCapped(HttpEntity entity, long maxBytes) throws IOException, FetchRefusal {
        if (entity == null) {
            return new byte[0];
        }
        if (entity.getContentLength() > maxBytes) {
            throw tooLarge(maxBytes);
        }
        // Not closed here: closing the stream first reads the rest of the body,
        // however long. The stream is the response's, and exchange() drops the
        // connection before it closes the response.
        return readUpTo(entity.getContent(), maxBytes);
    }

    private static byte[] readUpTo(InputStream in, long maxBytes) throws IOException, FetchRefusal {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int read = in.read(buffer); read != -1; read = in.read(buffer)) {
            if (out.size() + (long) read > maxBytes) {
                throw tooLarge(maxBytes);
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /**
     * Streams the body to a new temp file in the private directory, hashing it on the way, under the cap
     * its first bytes choose (see {@link #fetchMedia}). The temp file is deleted on every way out but a
     * return.
     */
    private Spooled spool(HttpEntity entity, long fileMaxBytes, long avMaxBytes, Alarm alarm, long fileDeadline)
            throws IOException, FetchRefusal {
        long largest = Math.max(fileMaxBytes, avMaxBytes);
        long declared = entity == null ? -1 : entity.getContentLength();
        if (declared > largest) {
            throw tooLarge(largest);
        }
        // Not closed here: closing the stream first reads the rest of the body,
        // however long. The stream is the response's, and exchange() drops the
        // connection before it closes the response.
        InputStream in = entity == null ? InputStream.nullInputStream() : entity.getContent();
        byte[] head = in.readNBytes(SNIFF_WINDOW);
        Optional<AvKind> av = AvKind.sniff(head);
        boolean media = av.filter(AvKind::isAv).isPresent();
        if (!media) {
            alarm.bringForwardTo(fileDeadline);
        }
        long cap = media ? avMaxBytes : fileMaxBytes;
        if (declared > cap || head.length > cap) {
            throw tooLarge(cap);
        }
        Path file = Files.createTempFile(spoolDirectory(), "import-", ".tmp");
        boolean kept = false;
        try {
            MessageDigest digest = ContentHashes.sha256();
            digest.update(head);
            long size;
            try (OutputStream out = Files.newOutputStream(file)) {
                out.write(head);
                size = copyCapped(in, out, digest, head.length, cap);
            }
            Spooled spooled = new Spooled(file, size, ContentHashes.hex(digest.digest()), head, av);
            kept = true;
            return spooled;
        } finally {
            if (!kept) {
                deleteQuietly(file);
            }
        }
    }

    /** Copies the rest of {@code in}, refusing at the first byte that would take the total over {@code cap}. */
    private static long copyCapped(InputStream in, OutputStream out, MessageDigest digest, long already, long cap)
            throws IOException, FetchRefusal {
        byte[] buffer = new byte[COPY_BUFFER];
        long total = already;
        for (int read = in.read(buffer); read != -1; read = in.read(buffer)) {
            if (total + read > cap) {
                throw tooLarge(cap);
            }
            digest.update(buffer, 0, read);
            out.write(buffer, 0, read);
            total += read;
        }
        return total;
    }

    /**
     * The private temp directory, owner-only, named by this fetcher and never from a request; made again
     * if something (a temp cleaner) removed it.
     */
    private synchronized Path spoolDirectory() throws IOException {
        if (spool == null || !Files.isDirectory(spool)) {
            spool = spoolRoot == null ? Files.createTempDirectory(SPOOL_PREFIX, OWNER_ONLY)
                    : Files.createTempDirectory(spoolRoot, SPOOL_PREFIX, OWNER_ONLY);
        }
        return spool;
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException cleanup) {
            LOG.debug("Could not delete import temp path {}", path, cleanup);
        }
    }

    private static FetchRefusal tooLarge(long maxBytes) {
        return new FetchRefusal("Larger than this site's "
                + String.format(Locale.ROOT, "%.2f", maxBytes / 1_048_576.0) + " MB per-file limit.");
    }

    /**
     * The caller's name, else the URL's last path segment, else "image": its
     * extension dropped, reduced to letters, digits, dot, dash and underscore,
     * at most 100 of them, no dot or dash at either end; then {@code extension}
     * (the sniffed type's, or the URL's) is appended, or none when it is null.
     */
    static String fileName(String preferred, URI original, String extension) {
        String base = preferred;
        if (base == null || base.isBlank()) {
            String path = original.getPath() == null ? "" : original.getPath();
            base = path.substring(path.lastIndexOf('/') + 1);
        }
        base = EXTENSION.matcher(base.trim()).replaceFirst("");
        base = UNSAFE.matcher(base).replaceAll("-");
        if (base.length() > MAX_NAME) {
            base = base.substring(0, MAX_NAME);
        }
        base = LOOSE_ENDS.matcher(base).replaceAll("");
        String stem = base.isEmpty() ? "image" : base;
        return extension == null ? stem : stem + "." + extension;
    }

    private static String version() {
        Properties props = new Properties();
        try (InputStream in = RemoteImageFetcher.class.getResourceAsStream("/pressroom-version.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException e) {
            return "unknown";
        }
        return props.getProperty("ro.version", "unknown");
    }

    /** Stops the client and removes the private temp directory, which holds nothing once every fetched file is closed. */
    @Override
    public void close() {
        deadlines.shutdownNow();
        client.close(CloseMode.IMMEDIATE);
        Path dir;
        synchronized (this) {
            dir = spool;
            spool = null;
        }
        if (dir != null) {
            deleteQuietly(dir);
        }
    }

    /**
     * HttpClient's own plain socket is {@code new Socket()}, which the JDK
     * routes through a JVM-wide SOCKS proxy ({@code socksProxyHost}, or the
     * default ProxySelector). The builder's operator hook is the one place to
     * hand the operator a direct socket instead; the proxy argument, which
     * would come from a SocketConfig SOCKS address this fetcher never sets,
     * is ignored.
     */
    private static final class DirectConnectionsBuilder extends PoolingHttpClientConnectionManagerBuilder {
        @Override
        protected HttpClientConnectionOperator createConnectionOperator(
                SchemePortResolver ports, DnsResolver dns, TlsSocketStrategy tls) {
            return new DefaultHttpClientConnectionOperator(DirectConnectionsBuilder::directSocket, ports, dns,
                    RegistryBuilder.<TlsSocketStrategy>create().register(URIScheme.HTTPS.id, tls).build());
        }

        @SuppressFBWarnings(
                value = "UNENCRYPTED_SOCKET",
                justification = "This is the transport under both schemes: https connections are wrapped "
                        + "in TLS by the TlsSocketStrategy registered beside it, and a plain http socket is "
                        + "used only because the author's image URL said http.")
        private static Socket directSocket(Proxy ignored) {
            return new Socket(Proxy.NO_PROXY);
        }
    }

    /** What one request came back with: a redirect's Location, or else a body. */
    private record Answer<T>(String location, T body, String contentType) {
    }

    /** A completed download: the URL asked for (names come from it), the body and its Content-Type header. */
    private record Fetched<T>(URI original, T body, String contentType) {
    }

    /** A body streamed to a temp file: the file, its size and hash, its first bytes and what they are. */
    private record Spooled(Path path, long size, String sha256Hex, byte[] head, Optional<AvKind> av) {
    }

    /** Resolves through the delegate, then refuses the host if ANY of its addresses fails the policy. */
    static final class CheckingResolver implements DnsResolver {
        private final DnsResolver delegate;
        private final Predicate<InetAddress> allowed;

        CheckingResolver(DnsResolver delegate, Predicate<InetAddress> allowed) {
            this.delegate = delegate;
            this.allowed = allowed;
        }

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            InetAddress[] addresses = delegate.resolve(host);
            if (addresses == null || addresses.length == 0) {
                throw new UnknownHostException(host);
            }
            for (InetAddress address : addresses) {
                check(host, address);
            }
            return addresses;
        }

        /** The form the client calls; an answer it would turn into an unresolved address is refused too. */
        @Override
        public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
            List<InetSocketAddress> addresses = delegate.resolve(host, port);
            if (addresses == null || addresses.isEmpty()) {
                throw new UnknownHostException(host);
            }
            for (InetSocketAddress address : addresses) {
                if (address.isUnresolved()) {
                    throw new UnknownHostException(host);
                }
                check(host, address.getAddress());
            }
            return addresses;
        }

        private void check(String host, InetAddress address) throws NotPublicException {
            if (!allowed.test(address)) {
                throw new NotPublicException(host);
            }
        }

        @Override
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            return delegate.resolveCanonicalHostname(host);
        }
    }

    /** A host refused by the policy. An UnknownHostException, so the client unwinds as for a lookup failure. */
    static final class NotPublicException extends UnknownHostException {
        private static final long serialVersionUID = 1L;

        NotPublicException(String host) {
            super(host);
        }
    }
}
