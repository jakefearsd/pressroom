package com.wikantik.pressroom.ui.restapi.v1;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.boot.WebMvcConfig;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.controllers.PressroomHandlerInterceptor;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import com.wikantik.pressroom.ui.restapi.mcp.ApiCall;
import com.wikantik.pressroom.ui.restapi.mcp.ApiReply;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTables;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolCatalog;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolExecutor;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedTool;
import com.wikantik.pressroom.util.cache.CacheManager;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * The menu routes behind the production interceptors, for {@code
 * MenuApiTest} and {@code McpMenuActionsTest}: a real {@code
 * DispatcherServlet} from {@link WebMvcConfig}, so {@code
 * PressroomHandlerInterceptor} and {@code ApiScopeInterceptor} decide before
 * {@link MenuApi} runs (the recipe of {@code WeblogSettingsApiDispatchTest}).
 *
 * <p>User {@code owen} holds weblog {@code ADMIN} on {@code own} and
 * {@code other}, {@code POST} on {@code member} and nothing on
 * {@code foreign}; {@code root} is a site admin; {@code site} is the site
 * space. {@code own} has the page {@code about}, the category {@code travel}
 * and a menu the mocked manager keeps in memory, so a PUT then a GET round-trip.
 */
final class MenuApiDispatch implements AutoCloseable {

    private static final Map<String, String> OWEN_ROLES = Map.of(
            "own", WeblogPermission.ADMIN,
            "other", WeblogPermission.ADMIN,
            "member", WeblogPermission.POST);

    private static final List<ResolvedTool> TOOLS = McpToolCatalog.resolve(ApiRouteTables.real());

    @Configuration
    @EnableWebMvc
    static class Mvc {
    }

    final MockWeblogger tier = MockWeblogger.attached();
    private final Map<String, Weblog> weblogs = new HashMap<>();
    private final Map<Weblog, List<WeblogMenuItem>> menus = new HashMap<>();
    private final AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext();
    private final MockMvc mockMvc;

    MenuApiDispatch() {
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        PressroomHandlerInterceptor interceptor = new PressroomHandlerInterceptor(provider, tier.weblogger());
        MenuApi menuApi = new MenuApi();
        menuApi.weblogger = tier.weblogger();
        context.setServletContext(new MockServletContext());
        context.register(Mvc.class);
        context.addBeanFactoryPostProcessor(factory -> {
            factory.registerSingleton("webMvcConfig", new WebMvcConfig(interceptor));
            factory.registerSingleton("menuApi", menuApi);
            factory.registerSingleton("apiExceptionHandler", new ApiExceptionHandler());
        });
        context.refresh();
        mockMvc = webAppContextSetup(context).build();
    }

    /** The site afresh: every stub reset, the menus empty. */
    void reset() throws Exception {
        Mockito.reset(tier.weblogManager(), tier.userManager(), tier.weblogPageManager(),
                tier.weblogEntryManager(), tier.weblogMenuManager());
        SecurityContextHolder.clearContext();
        weblogs.clear();
        menus.clear();
        for (String handle : List.of("own", "other", "member", "foreign", "site")) {
            Weblog weblog = new Weblog();
            weblog.setId("weblog-" + handle);
            weblog.setHandle(handle);
            weblog.setName("Blog " + handle);
            weblog.setActive(Boolean.TRUE);
            weblog.setSiteSpace("site".equals(handle));
            weblogs.put(handle, weblog);
            when(tier.weblogManager().getWeblogByHandle(handle)).thenReturn(weblog);
        }
        for (String name : List.of("owen", "root")) {
            User user = new User();
            user.setUserName(name);
            when(tier.userManager().getUserByUserName(name)).thenReturn(user);
        }
        when(tier.userManager().checkPermission(any(), any())).thenAnswer(call -> {
            User user = call.getArgument(1);
            if ("root".equals(user.getUserName())) {
                return true;
            }
            if (call.getArgument(0) instanceof GlobalPermission asked) {
                return new GlobalPermission(List.of(GlobalPermission.WEBLOG)).implies(asked);
            }
            if (call.getArgument(0) instanceof WeblogPermission asked) {
                String level = OWEN_ROLES.get(asked.getObjectId());
                return level != null
                        && new WeblogPermission(weblogs.get(asked.getObjectId()), List.of(level)).implies(asked);
            }
            return false;
        });

        Weblog own = weblog("own");
        WeblogPage about = new WeblogPage();
        about.setId("about");
        about.setWeblog(own);
        about.setStatus(WeblogPage.PubStatus.PUBLISHED);
        when(tier.weblogPageManager().getPage("about")).thenReturn(about);
        WeblogPage theirs = new WeblogPage();
        theirs.setId("theirs");
        theirs.setWeblog(weblog("other"));
        theirs.setStatus(WeblogPage.PubStatus.PUBLISHED);
        when(tier.weblogPageManager().getPage("theirs")).thenReturn(theirs);
        WeblogCategory travel = new WeblogCategory(own, "Travel", null, null);
        travel.setId("travel");
        when(tier.weblogEntryManager().getWeblogCategories(own)).thenReturn(List.of(travel));

        // The manager keeps each weblog's rows in memory, so a PUT then a GET round-trips.
        doAnswer(call -> {
            menus.put(call.getArgument(0), new ArrayList<>(call.<List<WeblogMenuItem>>getArgument(1)));
            return null;
        }).when(tier.weblogMenuManager()).replaceMenu(any(), any());
        when(tier.weblogMenuManager().getMenu(any()))
                .thenAnswer(call -> menus.getOrDefault(call.<Weblog>getArgument(0), List.of()));
    }

    Weblog weblog(String handle) {
        return weblogs.get(handle);
    }

    void signIn(String user, String pin, ApiToken.Role role) {
        var auth = new UsernamePasswordAuthenticationToken(user, null, List.of());
        auth.setDetails(new ApiPrincipal(user, pin, role, "token-1"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /** One request to {@code path} (relative to {@code /api}), the cache's static expiry stubbed out. */
    MvcResult send(String method, String path, String json) throws Exception {
        try (MockedStatic<CacheManager> _ = mockStatic(CacheManager.class)) {
            var builder = request(HttpMethod.valueOf(method), "/api" + path).servletPath("/api").pathInfo(path);
            if (json != null) {
                builder.contentType(MediaType.APPLICATION_JSON).content(json);
            }
            return mockMvc.perform(builder).andReturn();
        }
    }

    /** One MCP tool call, dispatched to its route as the endpoint does. */
    CallToolResult tool(String name, Map<String, Object> args) {
        ResolvedTool resolved = TOOLS.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
        McpToolExecutor executor = new McpToolExecutor((mcpRequest, call) -> dispatch(call));
        return executor.call(new MockHttpServletRequest("POST", "/api/mcp"), resolved, args);
    }

    private ApiReply dispatch(ApiCall call) {
        try {
            MvcResult result = send(call.method(), call.path(), call.jsonBody());
            return new ApiReply(result.getResponse().getStatus(), result.getResponse().getContentType(),
                    result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        SecurityContextHolder.clearContext();
        context.close();
        tier.detach();
    }
}
