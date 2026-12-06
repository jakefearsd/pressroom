/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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
package com.wikantik.pressroom.ui.controllers.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link FormThrottle}: the config-driven throttle the contact, subscribe and
 * password-reset forms share. The properties are read on first use, not at
 * construction, and the on/off switch is read on every call.
 */
class FormThrottleTest {

    private static final String P = "formthrottletest.throttle";

    private static FormThrottle throttle() {
        return FormThrottle.fromConfig(P, 10, 60, 250, "Test throttle", "hits");
    }

    @Test
    void disabledThrottleNeverReportsAbuseAndCountsNothing() {
        String prev = ControllerTestFixture.setConfigProperty(P + ".enabled", "false");
        String thr = ControllerTestFixture.setConfigProperty(P + ".threshold", "0");
        try {
            FormThrottle t = throttle();
            t.processHit("1.2.3.4");
            assertFalse(t.isAbusive("1.2.3.4"));
        } finally {
            ControllerTestFixture.restoreConfigProperty(P + ".enabled", prev);
            ControllerTestFixture.restoreConfigProperty(P + ".threshold", thr);
        }
    }

    @Test
    void thresholdIsReadOnFirstUseNotAtConstruction() {
        FormThrottle t = throttle();
        String thr = ControllerTestFixture.setConfigProperty(P + ".threshold", "0");
        try {
            assertFalse(t.isAbusive("a"));
            t.processHit("a");
            assertTrue(t.isAbusive("a"), "a threshold of 0 set after construction must apply");
        } finally {
            ControllerTestFixture.restoreConfigProperty(P + ".threshold", thr);
        }
    }

    @Test
    void sizingIsFixedAfterFirstUse() {
        String thr = ControllerTestFixture.setConfigProperty(P + ".threshold", "0");
        try {
            FormThrottle t = throttle();
            t.processHit("a");
            ControllerTestFixture.setConfigProperty(P + ".threshold", "1000");
            assertTrue(t.isAbusive("a"), "the throttle is built once and never resized");
        } finally {
            ControllerTestFixture.restoreConfigProperty(P + ".threshold", thr);
        }
    }

    @Test
    void unparseableThresholdFallsBackToTheDefault() {
        String thr = ControllerTestFixture.setConfigProperty(P + ".threshold", "ten");
        try {
            FormThrottle t = FormThrottle.fromConfig(P, 1, 60, 250, "Test throttle", "hits");
            t.processHit("a");
            assertFalse(t.isAbusive("a"));
            t.processHit("a");
            assertTrue(t.isAbusive("a"), "the default threshold of 1 applies");
        } finally {
            ControllerTestFixture.restoreConfigProperty(P + ".threshold", thr);
        }
    }

    @Test
    void enabledSwitchIsReadOnEveryCall() {
        String thr = ControllerTestFixture.setConfigProperty(P + ".threshold", "0");
        try {
            FormThrottle t = throttle();
            t.processHit("a");
            assertTrue(t.isAbusive("a"));
            String prev = ControllerTestFixture.setConfigProperty(P + ".enabled", "false");
            try {
                assertFalse(t.isAbusive("a"));
            } finally {
                ControllerTestFixture.restoreConfigProperty(P + ".enabled", prev);
            }
        } finally {
            ControllerTestFixture.restoreConfigProperty(P + ".threshold", thr);
        }
    }
}
