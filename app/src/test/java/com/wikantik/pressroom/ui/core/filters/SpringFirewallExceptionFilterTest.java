package com.wikantik.pressroom.ui.core.filters;

import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.apache.logging.log4j.Level;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogCapture;
import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.firewall.RequestRejectedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * A URL the Spring firewall rejects (encoded slashes, path traversal) must
 * read as a plain 404 to the client, not as the 500 the container would
 * otherwise produce, while any other failure still reaches the container.
 */
class SpringFirewallExceptionFilterTest {

    private final SpringFirewallExceptionFilter filter = new SpringFirewallExceptionFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/blog/%2e%2e/secret");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final FilterChain chain = mock(FilterChain.class);

    @Test
    void aRequestTheFirewallRejectsIsAnsweredWith404() throws Exception {
        doThrow(new RequestRejectedException("The request was rejected because the URL contained a potentially malicious String"))
                .when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        assertEquals(404, response.getStatus());
        assertEquals("", response.getContentAsString(), "nothing about the rejection is echoed to the client");
    }

    /**
     * Scanners trip the firewall constantly; a WARN per probe, full URL and
     * all, drowned the log. The rejection is still there at DEBUG.
     */
    @Test
    void aRejectionIsLoggedAtDebugNotWarn() throws Exception {
        doThrow(new RequestRejectedException("The request was rejected because the URL was not normalized"))
                .when(chain).doFilter(request, response);

        try (SsoLogCapture capture = SsoLogCapture.everyLogger()) {
            filter.doFilter(request, response, chain);

            assertTrue(capture.lines(Level.WARN).isEmpty(), "warned: " + capture.lines(Level.WARN));
            assertTrue(capture.lines(Level.INFO).isEmpty(), "logged at INFO: " + capture.lines(Level.INFO));
            assertTrue(capture.lines(Level.DEBUG).stream().anyMatch(line -> line.contains("not normalized")),
                    "the rejection is kept at DEBUG: " + capture.lines(Level.DEBUG));
        }
        assertEquals(404, response.getStatus());
    }

    @Test
    void anAcceptableRequestPassesStraightThrough() throws Exception {
        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertEquals(200, response.getStatus());
        assertNull(response.getErrorMessage());
    }

    @Test
    void anyOtherFailureIsNotSwallowedAsA404() throws Exception {
        ServletException boom = new ServletException("render failed");
        doThrow(boom).when(chain).doFilter(request, response);

        ServletException thrown = assertThrows(ServletException.class, () -> filter.doFilter(request, response, chain));

        assertSame(boom, thrown);
        assertEquals(200, response.getStatus(), "the filter must not have answered for it");
    }

    /**
     * PostgreSQL cannot store a NUL character, so a query value holding one
     * (cat=%00, tags=%00, entry=%00, a blog search's cat=%00) reached a query
     * and surfaced as a 500 page. Tomcat already answers 400 for a NUL in the
     * path; the query gets the same answer, before anything reads it.
     */
    @Test
    void aNulByteInTheQueryIsAnswered400WithoutReachingTheChain() throws Exception {
        for (String query : new String[] {"cat=%00", "page=1&tags=a%00b", "q=%00", "cat=%2500x%00"}) {
            MockHttpServletRequest nul = new MockHttpServletRequest("GET", "/blog/");
            nul.setQueryString(query);
            MockHttpServletResponse out = new MockHttpServletResponse();
            FilterChain untouched = mock(FilterChain.class);

            filter.doFilter(nul, out, untouched);

            assertEquals(400, out.getStatus(), query);
            org.mockito.Mockito.verifyNoInteractions(untouched);
        }
    }

    @Test
    void anEncodedPercentFollowedByZerosIsNotANulByte() throws Exception {
        MockHttpServletRequest literal = new MockHttpServletRequest("GET", "/blog/");
        literal.setQueryString("q=%2500&r=100%25&s=%0A");

        filter.doFilter(literal, response, chain);

        verify(chain).doFilter(literal, response);
        assertEquals(200, response.getStatus());
    }
    /**
     * The query check did not see a form's body: a NUL posted to the remaining
     * JSP forms (login, password reset, the reader account, unsubscribe) or a
     * reader comment reached a lookup or an insert and was a 500. A posted
     * form gets the same 400, in a value or a name.
     */
    @Test
    void aNulByteInAPostedFormIsAnswered400WithoutReachingTheChain() throws Exception {
        String[][] forms = {{"username", "maiia\0"}, {"email", "a\0@b.c"}, {"bad\0name", "x"}};
        for (String[] field : forms) {
            MockHttpServletRequest nul = new MockHttpServletRequest("POST", "/pressroom-ui/login");
            // a media type's name is case-insensitive
            nul.setContentType(field[0].equals("email") ? "Application/X-WWW-Form-URLEncoded"
                    : "application/x-www-form-urlencoded");
            nul.addParameter("ok", "fine");
            nul.addParameter(field[0], field[1]);
            MockHttpServletResponse out = new MockHttpServletResponse();
            FilterChain untouched = mock(FilterChain.class);

            filter.doFilter(nul, out, untouched);

            assertEquals(400, out.getStatus(), field[0]);
            org.mockito.Mockito.verifyNoInteractions(untouched);
        }
    }

    @Test
    void aPostedFormWithoutANulPassesThrough() throws Exception {
        MockHttpServletRequest form = new MockHttpServletRequest("POST", "/pressroom-ui/login");
        form.setContentType("application/x-www-form-urlencoded; charset=UTF-8");
        form.addParameter("username", "maiia");
        form.addParameter("note", "100%00 sure", "line\nbreak");

        filter.doFilter(form, response, chain);

        verify(chain).doFilter(form, response);
        assertEquals(200, response.getStatus());
    }

    /**
     * Only a urlencoded form's parameters are read here: reading a multipart
     * body's (an upload) this early would parse it before the multipart
     * resolver, and a JSON body has none (NulRejectingJsonModule covers it).
     */
    @Test
    void aBodyThatIsNotAUrlencodedFormIsNotRead() throws Exception {
        for (String type : new String[] {"multipart/form-data; boundary=x", "application/json", null}) {
            MockHttpServletRequest other = new MockHttpServletRequest("POST", "/api/v1/media");
            other.setContentType(type);
            other.addParameter("parsed-elsewhere", "a\0b");
            MockHttpServletResponse out = new MockHttpServletResponse();
            FilterChain passes = mock(FilterChain.class);

            filter.doFilter(other, out, passes);

            verify(passes).doFilter(other, out);
        }
    }

    /** Reading a parameter would have the container buffer the whole body, of any size it allows, and use it up. */
    @Test
    void aProvidersSignOutCallKeepsItsBodyUnread() throws Exception {
        for (String path : new String[] {SsoPaths.BACKCHANNEL_PUBLIC, SsoPaths.BACKCHANNEL_STAFF}) {
            MockHttpServletRequest call = new MockHttpServletRequest("POST", "/pressroom" + path) {
                @Override
                public Map<String, String[]> getParameterMap() {
                    throw new AssertionError("read the form of " + getRequestURI());
                }
            };
            call.setContextPath("/pressroom");
            call.setContentType("application/x-www-form-urlencoded");
            FilterChain next = mock(FilterChain.class);

            filter.doFilter(call, response, next);

            verify(next).doFilter(call, response);
        }
    }
}
