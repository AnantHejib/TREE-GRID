package com.treesurvey.app

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import java.io.File

class SurveyNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun surveyMapAndRecordsRemainReachable() {
        compose.waitUntil(15000) { compose.onAllNodesWithText("Continue with phone").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue with phone").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("Your field workspace").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Start DBH calculation").assertIsDisplayed()
        screenshot("survey")
        compose.onNodeWithText("Map", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Fit trees").assertIsDisplayed()
        compose.onNodeWithText("Green: this phone  |  Blue: shared surveys. Tap a dot for details.").assertIsDisplayed()
        var mapState = ""
        compose.waitUntil(15000) {
            compose.runOnIdle {
                fun find(view: android.view.View): android.webkit.WebView? {
                    if (view is android.webkit.WebView) return view
                    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) {
                        find(view.getChildAt(i))?.let { return it }
                    }
                    return null
                }
                find(compose.activity.window.decorView)?.evaluateJavascript(
                    "typeof window.setSurveys === 'function' && document.querySelectorAll('.leaflet-pane').length > 0"
                ) { mapState = it }
            }
            mapState == "true"
        }
        screenshot("map")
        compose.onNodeWithText("Records", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Saved on this phone").assertIsDisplayed()
        screenshot("records")
        compose.onNodeWithText("Survey", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Start DBH calculation").assertIsDisplayed()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        android.os.SystemClock.sleep(2000) // Allow SurfaceFlinger and the asynchronous map WebView to draw.
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (name == "map") {
            var drawn = 0
            var total = 0
            for (y in bitmap.height / 4 until bitmap.height / 2 step 4) {
                for (x in bitmap.width / 4 until bitmap.width * 3 / 4 step 4) {
                    val color = bitmap.getPixel(x, y)
                    if (android.graphics.Color.red(color) < 245 || android.graphics.Color.green(color) < 245 || android.graphics.Color.blue(color) < 245) drawn++
                    total++
                }
            }
            org.junit.Assert.assertTrue("Map surface must draw visible content, not a blank white area", drawn > total / 20)
        }
        bitmap.recycle()
    }
}
