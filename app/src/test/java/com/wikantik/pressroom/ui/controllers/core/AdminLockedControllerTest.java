package com.wikantik.pressroom.ui.controllers.core;

import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.Authentication;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import com.wikantik.pressroom.ui.core.security.sso.SessionRights;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.config.WebloggerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.ui.ExtendedModelMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/** Tests for {@link AdminLockedController}, the page a refused unlock ends at. */
class AdminLockedControllerTest {

    private static final Path JSP = Path.of("src/main/webapp/WEB-INF/jsps/core/AdminLocked.jsp");

    private MockWeblogger weblogger;
    private AdminLockedController controller;
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/admin-locked.rol");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private ExtendedModelMap model;

    @BeforeEach
    void setUp() {
        weblogger = MockWeblogger.attached();
        ControllerTestFixture.useWeblogger(weblogger.weblogger());
        controller = ControllerTestFixture.withMessages(new AdminLockedController());
        model = new ExtendedModelMap();
        request.setContextPath("/pressroom");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        weblogger.detach();
        ControllerTestFixture.useDefaultWeblogger();
    }

    @ParameterizedTest
    @CsvSource({"not_connected,not_connected", "unavailable,unavailable", "refused,refused", "<script>,refused",
        ",refused"})
    void theReasonIsOneOfThree(String asked, String shown) {
        assertEquals(".AdminLocked", controller.show(asked, "/pressroom/pressroom-ui/app/", request, response, model));

        assertEquals(shown, model.getAttribute("lockedReason"));
        assertEquals("private, no-store", response.getHeader("Cache-Control"));
        assertEquals(200, response.getStatus());
    }

    /**
     * The page itself, whoever asks and whatever is configured: a limited session is sent on to the unlock
     * from there, and any other must not be sent to a staff sign-in that would replace its own.
     */
    @Test
    void tryAgainOpensThePage() {
        try (MockedStatic<WebloggerConfig> config = mockStatic(WebloggerConfig.class, CALLS_REAL_METHODS)) {
            for (String key : new String[] {"client.id", "client.secret", "discovery.uri"}) {
                config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc." + key)).thenReturn("x");
            }
            controller.show("refused", "/pressroom/pressroom-ui/app/x?a=1&b=2", request, response, model);
        }
        assertEquals("/pressroom/pressroom-ui/app/x?a=1&b=2", model.getAttribute("tryAgainUrl"));
    }

    @Test
    void onlyALimitedSessionIsToldItIsAReaders() {
        for (Authentication visitor : new Authentication[] {null, SsoSessions.publicSignIn("jake", "admin"),
                SsoSessions.limited("jake")}) {
            SecurityContextHolder.setContext(new SecurityContextImpl(visitor));
            controller.show("refused", null, request, response, model);
            assertEquals(SessionRights.isLimited(visitor), model.getAttribute("stillReader"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example/", "//evil.example", "/pressroom/", "javascript:alert(1)", ""})
    void anythingButAPageHereReturnsToTheAdminHome(String hostile) {
        controller.show("refused", hostile, request, response, model);

        assertEquals("/pressroom/pressroom-ui/app/", model.getAttribute("tryAgainUrl"));
    }

    @Test
    void aLimitedSessionMayReadIt() {
        assertFalse(controller.isUserRequired());
        assertEquals("adminLocked.title", controller.getPageTitle());
    }

    @Test
    void thePageOffersBothWaysInAndNeverMovesByItself() throws Exception {
        String page = Files.readString(JSP, StandardCharsets.UTF_8).replaceAll("(?s)<%--.*?--%>", "");

        assertTrue(page.contains("href=\"${fn:escapeXml(tryAgainUrl)}\""), page);
        assertTrue(page.contains("<c:param name=\"return\" value=\"${tryAgainUrl}\"/>"), page);
        assertTrue(page.replaceAll("\\s+", " ").contains("<c:if test=\"${stillReader}\"> <p class=\"empty-state-body\">"
                + "<spring:message code=\"adminLocked.stillReader\"/></p> </c:if>"), page);
        for (String moves : new String[] {"<script", "http-equiv", "sendRedirect", "onclick"}) {
            assertFalse(page.contains(moves), moves);
        }
    }
}
