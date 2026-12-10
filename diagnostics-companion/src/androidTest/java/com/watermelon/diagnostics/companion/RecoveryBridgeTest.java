package com.watermelon.diagnostics.companion;

import android.content.Context;
import android.content.Intent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.InputStream;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipEntry;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class RecoveryBridgeTest {
    @Test public void companionLauncherAndStoredCrashReadable() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertNotNull(ctx.getPackageManager().resolveActivity(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.getPackageName()),0));
        boolean summary = false, marker = false, sensitive = false;
        try (InputStream input = ctx.getContentResolver().openInputStream(RecoveryActivity.REPORT)) {
            assertNotNull(input);
            try (ZipInputStream zip = new ZipInputStream(input)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.getName().equals("summary.txt")) summary = true;
                    if (entry.getName().startsWith("sensitive/")) sensitive = true;
                    if (entry.getName().startsWith("crashes/") &&
                        RecoveryActivity.readLimited(zip,32000).contains("RECOVERY_TEST_MARKER")) marker = true;
                    zip.closeEntry();
                }
            }
        }
        assertTrue("Summary is missing",summary);
        assertTrue("Persisted player crash fixture is missing",marker);
        assertFalse("Default ZIP included sensitive entries",sensitive);
    }
}
