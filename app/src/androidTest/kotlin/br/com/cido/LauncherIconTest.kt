package br.com.cido

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.domain.model.AppIconVariant
import br.com.cido.ui.onboarding.applyLauncherIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LauncherIconTest {
    @Test fun eachVariantHasExactlyOneLauncher() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        try {
            AppIconVariant.entries.forEach { variant ->
                assertTrue(applyLauncherIcon(context, variant))
                @Suppress("DEPRECATION")
                val launchers = context.packageManager.queryIntentActivities(intent, 0)
                assertEquals("${context.packageName}.launcher.${variant.name}", launchers.single().activityInfo.name)
            }
        } finally {
            applyLauncherIcon(context, AppIconVariant.SLATE_INDIGO)
        }
    }
}
