package com.zcshou.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StorageUtilsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void testFormatBytes() {
        assertEquals("0 KB", StorageUtils.formatBytes(0));
        assertEquals("0 KB", StorageUtils.formatBytes(-5));
        assertEquals("512.0 KB", StorageUtils.formatBytes(512L * 1024L));
        assertEquals("2.50 MB", StorageUtils.formatBytes((long) (2.5 * 1024 * 1024)));
    }

    @Test
    public void testDirSizeAndClearContents() throws IOException {
        File root = tmp.newFolder("cache_root");
        File sub = new File(root, "tiles");
        assertTrue(sub.mkdirs());
        File f1 = new File(sub, "tile1.bin");
        File f2 = new File(root, "app.log");
        try (FileOutputStream os1 = new FileOutputStream(f1);
             FileOutputStream os2 = new FileOutputStream(f2)) {
            os1.write(new byte[4096]);
            os2.write(new byte[1024]);
        }

        assertEquals(5120L, StorageUtils.getDirSizeBytes(root));

        StorageUtils.clearDirContents(root);
        assertTrue(root.exists());
        assertFalse(sub.exists());
        assertFalse(f2.exists());
        assertEquals(0L, StorageUtils.getDirSizeBytes(root));
    }

    @Test
    public void testCacheLimitsAreReasonable() {
        assertEquals(20L * 1024L * 1024L, StorageUtils.OSM_CACHE_MAX_BYTES);
        assertTrue(StorageUtils.OSM_CACHE_TRIM_BYTES < StorageUtils.OSM_CACHE_MAX_BYTES);
    }
}
