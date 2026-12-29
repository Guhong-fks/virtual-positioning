package com.zcshou.network;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AppUpdateCheckerTest {
    @Test
    public void testCompareVersions() {
        assertTrue(AppUpdateChecker.compareVersions("v2.2.0", "2.1.0") > 0);
        assertTrue(AppUpdateChecker.compareVersions("2.10.0", "2.2.0") > 0);
        assertEquals(0, AppUpdateChecker.compareVersions("v2.2.0", "2.2.0"));
        assertTrue(AppUpdateChecker.compareVersions("v2.1.9", "2.2.0") < 0);
        assertTrue(AppUpdateChecker.compareVersions("v2.3.0-beta1", "2.2.0") > 0);
    }
}
