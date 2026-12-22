/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */

package com.wikantik.pressroom.ui.core.filters;

import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.IOException;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.web.firewall.RequestRejectedException;

/**
 * <p>The spring default firewall ({@link org.springframework.security.web.firewall.StrictHttpFirewall}) 
 * is throwing exceptions if it decides to block a request. For example double slashes (//) in the request are
 * interpreted as non-normalized URL and rejected by throwing RequestRejectedExceptions.
 * Those exceptions are caught by the server and cause 500 errors which isn't very nice behavior.</p>
 * 
 * <p>The most straightforward way to handle this seems to be a servlet filter.</p>
 * 
 * @see org.springframework.security.web.firewall.StrictHttpFirewall
 */
public class SpringFirewallExceptionFilter implements Filter {
    
    private static final Logger log = LoggerFactory.getLogger(SpringFirewallExceptionFilter.class);

    @Override
    @SuppressFBWarnings(
            value = "BC_UNCONFIRMED_CAST",
            justification = "This application is deployed exclusively over HTTP -- every filter is "
                    + "registered via a FilterRegistrationBean against Spring Boot's embedded Tomcat "
                    + "HTTP connector (ServletRegistrationConfig), and no other protocol connector is "
                    + "ever configured. The servlet container therefore guarantees doFilter is invoked "
                    + "only with HttpServletRequest/HttpServletResponse; the cast is unconfirmed only "
                    + "under the general, protocol-independent Filter contract, not in this deployment.")
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        // A NUL in a query value cannot be stored or compared by PostgreSQL, so
        // wherever it reached a lookup (a category, a tag, an anchor) the answer
        // was a 500. Tomcat answers 400 for a NUL in the path; so does this.
        // A posted form is the same: the remaining JSP forms and a reader's
        // comment put their fields into lookups and inserts.
        String query = ((HttpServletRequest) request).getQueryString();
        boolean nulInQuery = query != null && query.contains("%00");
        if (nulInQuery || nulInPostedForm((HttpServletRequest) request)) {
            log.debug("NUL byte in the {} of {}", nulInQuery ? "query" : "form",
                    ((HttpServletRequest) request).getRequestURL());
            ((HttpServletResponse) response).sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        try {
            chain.doFilter(request, response);
        } catch (RequestRejectedException ex) {
            
            HttpServletRequest req = (HttpServletRequest) request;
            HttpServletResponse resp = (HttpServletResponse) response;
            
            // url seems to be dangerous -> 404. DEBUG, not WARN: scanners trip
            // the firewall constantly, and a WARN per probe buried real warnings.
            log.debug("request rejected: {} cause: {}", req.getRequestURL(), ex.getMessage());
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            
        }
    }

    /**
     * Whether a urlencoded form carries a NUL in a field's name or value.
     * Only that content type is read here: CharEncodingFilter (order 10) has
     * set the encoding already, and a multipart body (an upload) must be left
     * for the multipart resolver; a JSON body has no parameters
     * ({@code NulRejectingJsonModule} refuses its NULs). A provider's sign-out
     * call is left unread too: {@code BackChannelLogoutFilter} reads its body itself,
     * up to a limit, and nothing in it but a signed token is used.
     */
    @SuppressFBWarnings(
            value = "SERVLET_CONTENT_TYPE",
            justification = "The type only decides whether this check reads the form. A client that sends a "
                    + "form under another type gets no form parameters from Tomcat either (it parses only "
                    + "a urlencoded body), so nothing it posts reaches the application unchecked.")
    private static boolean nulInPostedForm(HttpServletRequest request) {
        String type = request.getContentType();
        if (SsoPaths.isBackChannelLogout(request)
                || !Strings.CI.startsWith(type, "application/x-www-form-urlencoded")) {
            return false;
        }
        for (Map.Entry<String, String[]> field : request.getParameterMap().entrySet()) {
            if (field.getKey().indexOf('\0') >= 0) {
                return true;
            }
            for (String value : field.getValue()) {
                if (value != null && value.indexOf('\0') >= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void destroy() {}

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {}
    

}
