package com.zcshou.network;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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

    @Test
    public void testSelectLatestAndroidReleaseIgnoresDesktopDraftAndPrerelease() throws Exception {
        String json = "["
                + "{"
                + "  \"tag_name\": \"pc-v2.3.1\","
                + "  \"draft\": false,"
                + "  \"prerelease\": false,"
                + "  \"html_url\": \"https://github.com/Guhong-fks/virtual-positioning/releases/tag/pc-v2.3.1\","
                + "  \"body\": \"Desktop update\","
                + "  \"assets\": ["
                + "    {\"name\": \"LumiLoc_Desktop_2.3.1_win_x64_setup.exe\", \"browser_download_url\": \"https://example.com/setup.exe\"}"
                + "  ]"
                + "},"
                + "{"
                + "  \"tag_name\": \"v2.4.0-beta1\","
                + "  \"draft\": false,"
                + "  \"prerelease\": true,"
                + "  \"html_url\": \"https://github.com/Guhong-fks/virtual-positioning/releases/tag/v2.4.0-beta1\","
                + "  \"assets\": []"
                + "},"
                + "{"
                + "  \"tag_name\": \"v2.5.0\","
                + "  \"draft\": true,"
                + "  \"prerelease\": false,"
                + "  \"html_url\": \"https://github.com/Guhong-fks/virtual-positioning/releases/tag/v2.5.0\","
                + "  \"assets\": []"
                + "},"
                + "{"
                + "  \"tag_name\": \"v2.2.5\","
                + "  \"draft\": false,"
                + "  \"prerelease\": false,"
                + "  \"html_url\": \"https://github.com/Guhong-fks/virtual-positioning/releases/tag/v2.2.5\","
                + "  \"body\": \"Android fix\","
                + "  \"assets\": ["
                + "    {\"name\": \"LumiLoc_2.2.5_arm64-v8a_debug.apk\", \"browser_download_url\": \"https://example.com/debug.apk\"},"
                + "    {\"name\": \"LumiLoc_2.2.5_arm64-v8a_release.apk\", \"browser_download_url\": \"https://example.com/release.apk\"}"
                + "  ]"
                + "},"
                + "{"
                + "  \"tag_name\": \"v2.2.4\","
                + "  \"draft\": false,"
                + "  \"prerelease\": false,"
                + "  \"html_url\": \"https://github.com/Guhong-fks/virtual-positioning/releases/tag/v2.2.4\","
                + "  \"assets\": []"
                + "}"
                + "]";

        AppUpdateChecker.ReleaseInfo selected = AppUpdateChecker.selectLatestAndroidRelease(json);
        assertNotNull(selected);
        assertEquals("v2.2.5", selected.tagName);
        assertEquals("https://example.com/release.apk", selected.downloadUrl);
        assertEquals("Android fix", selected.releaseNotes);
    }

    @Test
    public void testSelectLatestAndroidReleasePicksHighestSemverAndFallbackApk() throws Exception {
        String json = "["
                + "{"
                + "  \"tag_name\": \"v2.2.4\","
                + "  \"draft\": false,"
                + "  \"prerelease\": false,"
                + "  \"html_url\": \"https://example.com/v2.2.4\","
                + "  \"assets\": []"
                + "},"
                + "{"
                + "  \"tag_name\": \"v2.3.0\","
                + "  \"draft\": false,"
                + "  \"prerelease\": false,"
                + "  \"html_url\": \"https://example.com/v2.3.0\","
                + "  \"assets\": ["
                + "    {\"name\": \"LumiLoc_2.3.0.apk\", \"browser_download_url\": \"https://example.com/v2.3.0.apk\"}"
                + "  ]"
                + "}"
                + "]";

        AppUpdateChecker.ReleaseInfo selected = AppUpdateChecker.selectLatestAndroidRelease(json);
        assertNotNull(selected);
        assertEquals("v2.3.0", selected.tagName);
        assertEquals("https://example.com/v2.3.0.apk", selected.downloadUrl);
    }

    @Test
    public void testSelectLatestAndroidReleaseReturnsNullWhenOnlyDesktopExists() throws Exception {
        String json = "[{\"tag_name\": \"pc-v2.3.1\", \"draft\": false, \"prerelease\": false, \"assets\": []}]";
        assertNull(AppUpdateChecker.selectLatestAndroidRelease(json));
    }
}
