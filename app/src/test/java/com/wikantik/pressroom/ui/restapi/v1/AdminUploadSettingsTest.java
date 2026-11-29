package com.wikantik.pressroom.ui.restapi.v1;

import java.util.Map;

import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.discovery.DiscoveryManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/**
 * The video and audio upload limit is an ordinary runtime setting: the Global Config API lists it (and its
 * definition, which draws the screen's field), and the same PATCH that sets {@code uploads.file.maxsize} sets it.
 * The MCP {@code config} tool is a thin wrapper over these two routes, so one pin covers both doors.
 */
class AdminUploadSettingsTest {

    private Weblogger weblogger;
    private PropertiesManager properties;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        weblogger = mock(Weblogger.class);
        properties = mock(PropertiesManager.class);
        when(weblogger.getPropertiesManager()).thenReturn(properties);
        when(weblogger.getDiscoveryManager()).thenReturn(mock(DiscoveryManager.class));
        when(weblogger.getWeblogManager()).thenReturn(mock(WeblogManager.class));
        when(weblogger.getWeblogPageManager()).thenReturn(mock(WeblogPageManager.class));
        AdminApi controller = new AdminApi();
        controller.weblogger = weblogger;
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    @Test
    void globalConfigApiListsAvMaxsize() throws Exception {
        String list = mvc.perform(get("/v1/admin/config")).andReturn().getResponse().getContentAsString();
        assertTrue(list.contains("{\"name\":\"uploads.av.maxsize\",\"value\":\"90.00\",\"type\":\"float\"}"), list);
        assertTrue(list.contains("{\"name\":\"uploads.dir.maxsize\",\"value\":\"3072.00\",\"type\":\"float\"}"), list);

        String defs = mvc.perform(get("/v1/admin/config/definitions")).andReturn().getResponse().getContentAsString();
        assertTrue(defs.contains("\"name\":\"uploads.av.maxsize\",\"key\":\"configForm.maxAvSize\""), defs);
        assertTrue(defs.indexOf("uploads.file.maxsize") < defs.indexOf("uploads.av.maxsize"));
        assertTrue(defs.indexOf("uploads.av.maxsize") < defs.indexOf("uploads.dir.maxsize"));
    }

    @Test
    void mcpConfigToolCanSetAvMaxsize() throws Exception {
        when(properties.getProperty("uploads.av.maxsize"))
                .thenReturn(new RuntimeConfigProperty("uploads.av.maxsize", "90.00"));

        String body = mvc.perform(patch("/v1/admin/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"uploads.av.maxsize\":\"200\"}")).andReturn().getResponse().getContentAsString();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, RuntimeConfigProperty>> captor = ArgumentCaptor.forClass(Map.class);
        verify(properties).saveProperties(captor.capture());
        assertEquals("200", captor.getValue().get("uploads.av.maxsize").getValue());
        assertTrue(body.contains("uploads.av.maxsize"), body);
    }

    /**
     * The server's multipart parser takes no file over about 953 MB, so a larger video and audio limit could
     * never be met: the save is refused, naming the ceiling, and nothing is stored.
     */
    @Test
    void anAvLimitAboveTheMultipartCapIsRefused() throws Exception {
        var response = mvc.perform(patch("/v1/admin/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"uploads.av.maxsize\":\"2000\"}")).andReturn().getResponse();
        String body = response.getContentAsString();

        assertEquals(400, response.getStatus(), body);
        assertTrue(body.contains("\"code\":\"config.aboveUploadCap\""), body);
        assertTrue(body.contains("953.67 MB"), body);
        verify(properties, never()).saveProperties(any());
    }

    @Test
    void anAvLimitAtTheMultipartCapIsStored() throws Exception {
        when(properties.getProperty("uploads.av.maxsize"))
                .thenReturn(new RuntimeConfigProperty("uploads.av.maxsize", "90.00"));
        var response = mvc.perform(patch("/v1/admin/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"uploads.av.maxsize\":\"953.67\"}")).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
    }

    @Test
    void anUnparsableAvLimitIsRefused() throws Exception {
        String body = mvc.perform(patch("/v1/admin/config").contentType(MediaType.APPLICATION_JSON)
                .content("{\"uploads.av.maxsize\":\"huge\"}")).andReturn().getResponse().getContentAsString();
        assertTrue(body.contains("config.notNumber"), body);
    }
}
