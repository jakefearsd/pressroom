<%--
  Licensed to the Apache Software Foundation (ASF) under one or more
   contributor license agreements.  The ASF licenses this file to You
  under the Apache License, Version 2.0 (the "License"); you may not
  use this file except in compliance with the License.
  You may obtain a copy of the License at

      http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing, software
  distributed under the License is distributed on an "AS IS" BASIS,
  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and
  limitations under the License.  For additional information regarding
  copyright in this work, please see the NOTICE file in the top level
  directory of this distribution.
--%>
<%@ include file="/WEB-INF/jsps/taglibs-spring.jsp" %>
<%@ page session="false" %>
<%-- Why the staff sign-in did not open the admin area (AdminLockedController).
     Nothing here moves by itself: an automatic retry would be a redirect loop. Only while another page of
     the browser is unlocking does the controller have it look again (a Refresh header). --%>

<c:url var="passwordUrl" value="/pressroom-ui/login.rol">
    <c:param name="author" value="1"/>
    <c:param name="return" value="${tryAgainUrl}"/>
</c:url>

<div id="adminLockedPage" class="empty-state">
    <p class="empty-state-title">
    <c:choose>
        <c:when test="${lockedReason == 'not_connected'}"><spring:message code="adminLocked.notConnected"/></c:when>
        <c:when test="${lockedReason == 'unavailable'}"><spring:message code="adminLocked.unavailable"/></c:when>
        <c:when test="${lockedReason == 'waiting'}"><spring:message code="adminLocked.waiting"/></c:when>
        <c:otherwise><spring:message code="adminLocked.refused"/></c:otherwise>
    </c:choose>
    </p>
    <c:if test="${stillReader and lockedReason != 'waiting'}">
    <p class="empty-state-body"><spring:message code="adminLocked.stillReader"/></p>
    </c:if>
    <c:choose>
    <c:when test="${lockedReason == 'waiting'}">
    <a class="btn btn-primary" id="adminLockedHere" href="${fn:escapeXml(unlockHereUrl)}"><spring:message code="adminLocked.here"/></a>
    </c:when>
    <c:otherwise>
    <a class="btn btn-primary" id="adminLockedTryAgain" href="${fn:escapeXml(tryAgainUrl)}"><spring:message code="adminLocked.tryAgain"/></a>
    <%-- The staff realm goes on answering with the person it knows; signing out ends that too (SsoSignOut). --%>
    <c:if test="${lockedReason == 'refused' and stillReader}">
    <p class="mt-3"><a id="adminLockedOther" href="<c:url value='/pressroom-ui/logout.rol'/>"><spring:message code="login.sso.otherAccount"/></a></p>
    </c:if>
    </c:otherwise>
    </c:choose>
    <p class="mt-3"><a id="adminLockedPassword" href="${fn:escapeXml(passwordUrl)}"><spring:message code="adminLocked.password"/></a></p>
</div>
