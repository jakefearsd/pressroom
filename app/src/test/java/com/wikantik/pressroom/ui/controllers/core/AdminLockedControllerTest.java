package com.wikantik.pressroom.ui.controllers.core;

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
        weblogger.detach();
        ControllerTestFixture.useDefaultWeblogger();
    }

    private static MockedStatic<WebloggerConfig> staffOn() {
        MockedStatic<WebloggerConfig> config = mockStatic(WebloggerConfig.class, CALLS_REAL_METHODS);
        for (String key : new String[] {"client.id", "client.secret", "discovery.uri"}) {
            config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc." + key)).thenReturn("x");
        }
        return config;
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

    @Test
    void tryAgainStartsTheStaffSignInWithTheReturnPath() {
        try (MockedStatic<WebloggerConfig> _ = staffOn()) {
            controller.show("refused", "/pressroom/pressroom-ui/app/x?a=1&b=2", request, response, model);
        }
        assertEquals("/pressroom/pressroom-ui/sso/start?via=staff"
                + "&return=%2Fpressroom%2Fpressroom-ui%2Fapp%2Fx%3Fa%3D1%26b%3D2", model.getAttribute("tryAgainUrl"));
        assertEquals("/pressroom/pressroom-ui/app/x?a=1&b=2", model.getAttribute("returnPath"),
                "for the password form");
    }

    /** With the staff sign-in off its start is a 404, so the button asks for the page itself. */
    @Test
    void withTheStaffSignInOffTryAgainOpensThePage() {
        controller.show("unavailable", "/pressroom/pressroom-ui/app/x", request, response, model);

        assertEquals("/pressroom/pressroom-ui/app/x", model.getAttribute("tryAgainUrl"));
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
        assertTrue(page.contains("<c:param name=\"return\" value=\"${returnPath}\"/>"), page);
        for (String moves : new String[] {"<script", "http-equiv", "sendRedirect", "onclick"}) {
            assertFalse(page.contains(moves), moves);
        }
    }
}
