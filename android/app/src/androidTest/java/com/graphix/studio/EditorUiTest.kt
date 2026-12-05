package com.graphix.studio

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.graphix.studio.engine.Engine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T25: the real app UI — launch, create a project, draw with a finger, undo, open panels. */
@RunWith(AndroidJUnit4::class)
class EditorUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun t25_launchCreateDrawUndoAndPanels() {
        rule.onNodeWithTag("copyright").assertTextContains("Alireza", substring = true)
        rule.onNodeWithTag("home_new").performClick()
        rule.onNodeWithTag("new_width").performTextReplacement("600")
        rule.onNodeWithTag("new_height").performTextReplacement("400")
        rule.onNodeWithTag("new_create").performClick()
        rule.waitUntil(15_000) { runCatching { rule.onNodeWithTag("canvas").assertExists(); true }.getOrDefault(false) }
        rule.onNodeWithTag("undo").assertIsNotEnabled()
        val rev0 = runBlocking { Engine.revision() }
        rule.onNodeWithTag("tool_brush").performClick()
        rule.onNodeWithTag("canvas").performTouchInput {
            swipe(Offset(width * 0.3f, height * 0.5f), Offset(width * 0.7f, height * 0.5f), 400)
        }
        rule.waitUntil(15_000) { runCatching { rule.onNodeWithTag("undo").assertIsEnabled(); true }.getOrDefault(false) }
        assertTrue("the stroke reached the engine", runBlocking { Engine.revision() } != rev0)
        rule.onNodeWithTag("undo").performClick()
        rule.waitUntil(15_000) { runCatching { rule.onNodeWithTag("undo").assertIsNotEnabled(); true }.getOrDefault(false) }
        for (tag in listOf("open_layers", "panel_btn_gradient", "panel_btn_pattern", "panel_btn_export")) {
            rule.onNodeWithTag(tag).performClick()
            rule.waitForIdle()
            rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
        }
    }

    /** T33: Move tool — a two-finger pinch/twist transforms the active layer through the engine. */
    @Test
    fun t33_twoFingerLayerTransform() {
        rule.onNodeWithTag("home_new").performClick()
        rule.onNodeWithTag("new_width").performTextReplacement("400")
        rule.onNodeWithTag("new_height").performTextReplacement("300")
        rule.onNodeWithTag("new_create").performClick()
        rule.waitUntil(15_000) { runCatching { rule.onNodeWithTag("canvas").assertExists(); true }.getOrDefault(false) }
        // A normal (non-Background) layer with some paint on it.
        var vm: com.graphix.studio.ui.editor.EditorViewModel? = null
        rule.activityRule.scenario.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[com.graphix.studio.ui.editor.EditorViewModel::class.java] }
        vm!!.newLayer()
        rule.waitUntil(15_000) { vm!!.doc.layers.size >= 2 }
        rule.onNodeWithTag("tool_brush").performClick()
        rule.onNodeWithTag("canvas").performTouchInput { swipe(Offset(width * 0.35f, height * 0.5f), Offset(width * 0.65f, height * 0.5f), 300) }
        rule.waitUntil(15_000) { vm!!.doc.active?.bounds?.let { it[2] > 0 } == true }
        val before = runBlocking { Engine.revision() }
        rule.onNodeWithTag("tool_move").performClick()
        rule.onNodeWithTag("canvas").performTouchInput {
            val c = center
            pinch(Offset(c.x - 60f, c.y), Offset(c.x - 140f, c.y - 40f), Offset(c.x + 60f, c.y), Offset(c.x + 140f, c.y + 40f), 500)
        }
        rule.waitUntil(15_000) { runBlocking { Engine.revision() } != before }
        val history = runBlocking { Engine.inspect() }.obj!!.optJSONArray("history").toString()
        assertTrue("a transform step was recorded: $history", history.contains("Transform", ignoreCase = true))
    }
}
