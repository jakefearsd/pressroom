package com.wikantik.pressroom.ui.restapi;

import java.sql.SQLException;
import jakarta.servlet.http.HttpServletRequest;
import com.wikantik.pressroom.business.AnchorLockTimeoutException;
import com.wikantik.pressroom.business.UploadLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * The only place an API error body is built. Scoped to the restapi package so
 * it cannot change how the JSP controllers report failures.
 *
 * <p>A keyed problem's text is rendered in the language the request's
 * {@code Accept-Language} header asks for, when a bundle has it
 * ({@link ProblemMessages#localeFor}); a literal detail stays English. No
 * {@code Content-Language} is sent: a matched language can still fall back
 * to English key by key, so it would sometimes be false.
 */
@RestControllerAdvice(basePackageClasses = ApiExceptionHandler.class)
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final MessageSource messages;

    /** Renders from {@code ApplicationResources}, as the application's own message source does. */
    public ApiExceptionHandler() {
        this(ProblemMessages.applicationResources());
    }

    @Autowired
    public ApiExceptionHandler(MessageSource messages) {
        this.messages = messages;
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiProblem> handleApiException(ApiException ex, HttpServletRequest request) {
        return ResponseEntity.status(ex.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(ex, request));
    }

    /**
     * {@code ex} for this request: keyed text in the header's language. The
     * header itself, never {@code request.getLocale()}, which Tomcat answers
     * with the JVM default when the header is absent.
     */
    private ApiProblem problem(ApiException ex, HttpServletRequest request) {
        return ex.toProblem(request, messages);
    }

    /**
     * A malformed or empty request body -- Spring throws this during
     * argument resolution, before any controller method runs, so no
     * controller can catch it itself. Without this handler it fell through
     * to {@link #handleUnexpected}: an opaque 500 for a client mistake as
     * ordinary as a trailing comma, on every {@code *Api} controller in the
     * wave. The parser's own message can echo fragments of the request body
     * and internal type names, so -- same rule as {@link #handleUnexpected}
     * -- it is logged, never returned.
     *
     * <p>A body that arrived with no declared length and ran past
     * {@link ApiBodyLimitFilter#MAX_BODY_BYTES} fails here too, its
     * {@link ApiBodyLimitFilter.BodyTooLargeException} somewhere under the
     * reader's; it answers the 413 the filter gives a declared one.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiProblem> handleMalformedBody(HttpMessageNotReadableException ex,
                                                           HttpServletRequest request) {
        for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiBodyLimitFilter.BodyTooLargeException) {
                return handleApiException(ApiBodyLimitFilter.refusal(), request);
            }
        }
        log.info("Malformed request body at {}: {}", request.getRequestURI(), ex.getMessage());
        return handleApiException(ApiException.problem(ProblemCode.REQUEST_MALFORMED_BODY), request);
    }

    /**
     * A query parameter or path variable that will not convert to the type
     * the handler method declares -- {@code ?limit=abc} against an {@code
     * int limit} -- fires during argument resolution, before any controller
     * method runs, the same "no controller can catch it itself" shape as
     * {@link #handleMalformedBody}. Without this handler it fell through to
     * {@link #handleUnexpected}: a 500 for a client mistake as ordinary as a
     * non-numeric {@code limit}, on every list endpoint in the wave that
     * takes a typed {@code @RequestParam}/{@code @PathVariable}, not just
     * one controller. The parameter NAME is fine to echo back (it is part of
     * this API's own published contract); the rejected VALUE and the
     * conversion exception's own message are not, for the same leak-risk
     * reason {@link #handleMalformedBody} withholds the parser's message.
     * A client typo is not a server fault, so the log line carries no stack
     * trace.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiProblem> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                          HttpServletRequest request) {
        log.info("Type mismatch for parameter '{}' at {}", ex.getName(), request.getRequestURI());
        return handleApiException(
                ApiException.problemOnField(ex.getName(), takes(ex.getRequiredType()), ex.getName()), request);
    }

    /** The type-mismatch sentence: what the parameter takes, when its type says so. */
    private static ProblemCode takes(Class<?> type) {
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class) {
            return ProblemCode.PARAMETER_NOT_WHOLE_NUMBER;
        }
        if (type == double.class || type == Double.class || type == float.class || type == Float.class) {
            return ProblemCode.PARAMETER_NOT_NUMBER;
        }
        if (type == boolean.class || type == Boolean.class) {
            return ProblemCode.PARAMETER_NOT_BOOLEAN;
        }
        return ProblemCode.PARAMETER_INVALID_VALUE;
    }

    /**
     * A save gave up waiting for its weblog's anchor lock (another save of the
     * same weblog held it past {@code weblogentry.anchor.lockTimeoutSeconds}).
     * Nothing was saved and nothing is wrong with the request, so it is a
     * retryable 503, with Retry-After set to the lock timeout the exception
     * carries. Expected under load, so a WARN with no stack trace. MCP forwards
     * to the same route, so its tool error carries this same problem.
     */
    @ExceptionHandler(AnchorLockTimeoutException.class)
    public ResponseEntity<ApiProblem> handleAnchorLockTimeout(AnchorLockTimeoutException ex,
                                                               HttpServletRequest request) {
        log.warn("Anchor lock timeout after {}s for weblog {} at {}; answered 503",
                ex.getTimeoutSeconds(), ex.getWeblogHandle(), request.getRequestURI());
        return ResponseEntity.status(503)
                .header("Retry-After", Integer.toString(Math.max(1, ex.getTimeoutSeconds())))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(ApiException.problem(ProblemCode.SERVER_BUSY), request));
    }

    /**
     * A body the route cannot read for its media type ({@code
     * application/x-www-form-urlencoded}, {@code text/plain}), raised while
     * reading the {@code @RequestBody}, so inside the handler and here. A
     * client mistake: 415, logged at INFO, never the opaque 500. (A route
     * whose mapping declares {@code consumes}, the media upload, refuses
     * before any handler is chosen, so Spring answers that one itself.)
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiProblem> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex,
                                                                  HttpServletRequest request) {
        log.info("Unsupported request Content-Type at {}", request.getRequestURI());
        return handleApiException(ApiException.unsupportedMediaType(), request);
    }

    /**
     * An {@code Accept} no converter can write the result in ({@code
     * text/html}), raised while writing the return value. 406, logged at
     * INFO. The problem is still written as problem+json: a response whose
     * Content-Type is set is written in it whatever {@code Accept} says, and a
     * client that cannot read it can still read the status.
     */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ApiProblem> handleNotAcceptable(HttpMediaTypeNotAcceptableException ex,
                                                           HttpServletRequest request) {
        log.info("Unanswerable Accept at {}", request.getRequestURI());
        return handleApiException(ApiException.notAcceptable(), request);
    }

    /**
     * A multipart body over the server's own parser limit ({@link UploadLimits#MULTIPART_CAP_BYTES}). The
     * parse is lazy ({@code spring.servlet.multipart.resolve-lazily}), so it fails while the upload's
     * arguments are read, inside the handler and so here; eagerly it would fail before any handler was
     * chosen, where this advice is never asked, and the reader would get the container's bare 413. The
     * answer is a 413 naming the largest file the server takes, in the words of the per-file refusal
     * ({@code error.upload.filemax}), logged at INFO: a client's mistake.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiProblem> handleUploadTooLarge(MaxUploadSizeExceededException ex,
                                                           HttpServletRequest request) {
        log.info("Upload over the multipart limit at {}", request.getRequestURI());
        return handleApiException(ApiException.problem(ProblemCode.UPLOAD_TOO_LARGE,
                UploadLimits.MULTIPART_CAP_MEGABYTES.toPlainString()), request);
    }

    /**
     * Anything unforeseen. The cause is logged; the client is told nothing
     * about it, because an exception message here routinely carries schema
     * names, file paths and connection strings.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiProblem> handleUnexpected(Exception ex, HttpServletRequest request) {
        String sqlState = sqlStateOf(ex);
        if (UNIQUE_VIOLATION.equals(sqlState)) {
            // Two writes of one unique key raced past the application's own check; the database's key
            // refused the loser at commit. The key's name and values stay in the log.
            log.info("Unique key refused a write at {}: {}", request.getRequestURI(), ex.getMessage());
            return handleApiException(ApiException.problem(ProblemCode.RESOURCE_CONFLICT, ex), request);
        }
        if (sqlState != null && sqlState.startsWith(DATA_EXCEPTION_CLASS)) {
            // A value the database cannot hold (NUL, a date or number out of range, text past its column)
            // that no rule refused first. Kept at WARN with its stack: a rule is missing, even if the
            // caller can fix the request.
            log.warn("Database refused a value (SQLSTATE {}) at {}", sqlState, request.getRequestURI(), ex);
            return handleApiException(ApiException.problem(ProblemCode.REQUEST_INVALID, ex), request);
        }
        log.error("Unhandled API exception at {}", request.getRequestURI(), ex);
        return handleApiException(ApiException.internalError(), request);
    }

    private static final String UNIQUE_VIOLATION = "23505";

    /** How far down a cause chain the SQLSTATE is looked for; also ends a chain that loops. */
    private static final int MAX_CAUSE_DEPTH = 20;

    /** SQLSTATE class 22: data exception. */
    private static final String DATA_EXCEPTION_CLASS = "22";

    /** The first SQLSTATE found in {@code ex}'s cause chain, or null. */
    private static String sqlStateOf(Throwable ex) {
        Throwable t = ex;
        for (int depth = 0; t != null && depth < MAX_CAUSE_DEPTH; depth++, t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
