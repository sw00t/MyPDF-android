/*
 * MyReader, a private document viewer for Android.
 * Copyright (C) 2026 MyReader contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.sw00t.myreader

import android.app.assist.AssistContent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.contentcapture.ContentCaptureManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sw00t.myreader.pdf.PdfFeatures
import io.github.sw00t.myreader.ui.PrivacyShield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opens files through the real activity, the way a file manager does. */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class TextDocumentTest {

    @get:Rule val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun open(name: String, shows: String, block: (ActivityScenario<MainActivity>) -> Unit) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("content://io.github.sw00t.myreader.test.fixtures/$name"), "text/plain")
            .setClass(context, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            waitFor(shows)
            block(scenario)
        }
    }

    private fun waitFor(text: String) = try {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    } catch (e: ComposeTimeoutException) {
        // Say what was on screen instead, so a CI failure can be understood from the log.
        val shown = compose.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)
        }
        throw AssertionError("'$text' did not appear. On screen: $shown", e)
    }

    private fun clickLink(node: SemanticsNodeInteraction, target: String) {
        val layout = layoutOf(node)
        val text = layout.layoutInput.text
        val link = text.getLinkAnnotations(0, text.length).first { (it.item as LinkAnnotation.Clickable).tag == target }
        val box = layout.getBoundingBox(link.start + 1)
        node.performTouchInput { down(box.center); up() }
    }

    @Test fun markdownIsFormattedEvenWhenReportedAsPlainText() = open("notes.md", "Sample notes") {
        compose.onNodeWithText("notes.md").assertIsDisplayed()
        compose.onNodeWithText("Some bold text, code, old and a jump or a site.").assertIsDisplayed()
        compose.onNodeWithText("Apples").assertExists()
        compose.onNodeWithContentDescription("Draw").assertDoesNotExist()
    }

    @Test fun plainTextIsShownAsIs() = open("notes.txt", "second line") {
        compose.onNodeWithText("# plain, not a heading", substring = true).assertIsDisplayed()
    }

    @Test fun headingLinkJumpsWithinTheDocument() = open("notes.md", "Sample notes") {
        compose.onNodeWithText("Last part").assertDoesNotExist()
        clickLink(compose.onNodeWithText("Some bold", substring = true), "#last-part")
        waitFor("Last part")
        compose.onNodeWithText("Last part").assertIsDisplayed()
    }

    @Test fun webLinkOnlyShowsItsAddress() = open("notes.md", "Sample notes") {
        clickLink(compose.onNodeWithText("Some bold", substring = true), "https://example.com/page")
        waitFor("https://example.com/page")
        compose.onNodeWithText("External link").assertIsDisplayed()
        if (Build.VERSION.SDK_INT < 34) {
            // Keeps the address from the assistant, which skips secure windows.
            val dialog = WindowInspector.getGlobalWindowViews().last().layoutParams as WindowManager.LayoutParams
            assertTrue("dialog is not secure", dialog.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
    }

    @Test fun screenshotsStartBlockedOnlyOnAndroid12() = open("notes.md", "Sample notes") { scenario ->
        scenario.onActivity {
            val secure = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
            assertEquals(Build.VERSION.SDK_INT < 33, secure)
        }
    }

    /** PDFs offer only what the phone can do, and say when something may be missing. */
    @Test fun pdfButtonsMatchThePhone() {
        val features = PdfFeatures.ofThisPhone
        val notice = when {
            !features.text -> "filled-in form fields in PDFs"
            !features.annotations -> "stamps or text boxes in PDFs"
            else -> null
        }
        open("sample.pdf", notice ?: "sample.pdf") {
            waitFor("sample.pdf")
            fun check(node: SemanticsNodeInteraction, expected: Boolean) {
                if (expected) node.assertExists() else node.assertDoesNotExist()
            }
            check(compose.onNodeWithContentDescription("Draw"), features.annotations)
            check(compose.onNodeWithContentDescription("Search"), features.text)
            if (notice == null) compose.onNodeWithText("may look incomplete", substring = true).assertDoesNotExist()
            compose.onNodeWithContentDescription("More options").performClick()
            waitFor("About")
            check(compose.onNodeWithText("Save a copy"), features.annotations)
        }
    }

    @Test fun searchScrollsToTheMatch() = open("notes.md", "Sample notes") {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Find in document").performTextInput("needle")
        compose.onNodeWithText("needle").performImeAction()
        waitFor("1 of 1")
        waitFor("The needle is here.")
        compose.onNodeWithText("The needle is here.").assertIsDisplayed()
        compose.onNodeWithText("1 of 1").assertIsDisplayed()
    }

    @Test fun fileWithoutExtensionOpensAsText() = open("LICENSE", "second line") {
        compose.onNodeWithText("# plain, not a heading", substring = true).assertIsDisplayed()
    }

    @Test fun screenTextIsKeptFromAssistantAndContentCapture() = open("notes.md", "Sample notes") { scenario ->
        scenario.onActivity { activity ->
            val shield = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            assertTrue("$shield", shield is PrivacyShield)
            assertFalse(shield.isImportantForContentCapture)
            assertFalse(shield.isImportantForAutofill)
            assertFalse(ContentCaptureManager.isEnabled)
        }
    }

    @Test fun assistantIsNotToldWhichFileIsOpen() = open("notes.md", "Sample notes") { scenario ->
        scenario.onActivity { activity ->
            val content = AssistContent().apply {
                intent = activity.intent
                clipData = ClipData.newRawUri(null, activity.intent.data)
            }
            activity.onProvideAssistContent(content)
            assertEquals(null, content.intent?.data)
            assertEquals(null, content.clipData)
            assertEquals(null, content.webUri)
        }
    }

    @Test fun searchFieldIsHiddenFromAutofill() = open("notes.md", "Sample notes") {
        compose.onNodeWithContentDescription("Search").performClick()
        val type = compose.onNode(hasImeAction(ImeAction.Search)).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDataType)
        assertEquals(ContentDataType.None, type)
    }

    @Test fun selectedTextIsNotSavedOutsideTheApp() = open("notes.txt", "second line") { scenario ->
        waitUntilInFront(scenario)
        compose.onNodeWithText("second line", substring = true)
            .performTouchInput { longClick(androidx.compose.ui.geometry.Offset(60f, 20f)) }
        compose.waitForIdle()
        assertNotNull("Nothing was selected", waitForToolbarButton("Copy"))
        scenario.onActivity { activity ->
            val state = Bundle()
            InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(activity, state)
            val parcel = Parcel.obtain()
            val bytes = try {
                parcel.writeBundle(state)
                parcel.marshall()
            } finally {
                parcel.recycle()
            }
            // Parcels hold text as UTF-16 or UTF-8.
            listOf(Charsets.UTF_16LE, Charsets.UTF_8).forEach { charset ->
                val saved = String(bytes, Charsets.ISO_8859_1)
                listOf("plain", "heading", "second").forEach { word ->
                    assertFalse("$word was saved", String(word.toByteArray(charset), Charsets.ISO_8859_1) in saved)
                }
            }
        }
    }

    @Test fun closingAFileForgetsItsAddressAndBackLeavesTheApp() = open("notes.md", "Sample notes") { scenario ->
        var launchedWith: Intent? = null
        scenario.onActivity { launchedWith = it.intent }
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) {
            var address: Uri? = null
            scenario.onActivity { address = it.intent.data }
            address == null
        }
        compose.waitForIdle()
        scenario.onActivity {
            // ActivityScenario recognizes the activity by this intent.
            it.intent = launchedWith
            it.onBackPressedDispatcher.onBackPressed()
            assertTrue(it.isFinishing)
        }
        val deadline = SystemClock.uptimeMillis() + 20_000
        while (scenario.state != Lifecycle.State.DESTROYED && SystemClock.uptimeMillis() < deadline) Thread.sleep(100)
        assertEquals(Lifecycle.State.DESTROYED, scenario.state)
    }

    @Test fun hostileLayoutsDoNotCrash() = open("hostile.md", "Hostile") {
        // Larger text makes every limit easier to reach. Visit all of it at both sizes.
        repeat(2) {
            repeat(6) {
                compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
                compose.waitForIdle()
            }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            repeat(11) { menu("Larger text") }
        }
        compose.onNodeWithText("Hostile").assertExists()
    }

    @Test fun hugeTablesAreShownAsTextInsteadOfRunningOutOfMemory() = open("memory.md", "Sample memory") {
        compose.onNodeWithText("|a|a|a", substring = true).assertExists()
    }

    @Test fun readingPlaceSurvivesNightReadingTextSizeAndRotation() = open("long.txt", "Line 1 ") { scenario ->
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(7)
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        val start = topLine()
        assertTrue("did not scroll: $start", start > 100)

        menu("Night reading")
        assertEquals("night reading", start, topLine())
        repeat(6) { menu("Larger text") }
        assertNear("larger", start)
        repeat(6) { menu("Smaller text") }
        assertNear("smaller", start)

        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        compose.waitUntil(20_000) {
            var landscape = false
            scenario.onActivity { landscape = it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
            landscape
        }
        assertNear("rotated", start)
    }

    @Test fun searchScrollsWideTablesSideways() = open("wide.md", "Sample wide") {
        compose.onNodeWithText("faraway").assertIsNotDisplayed()
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Find in document").performTextInput("faraway")
        compose.onNode(hasText("faraway") and hasImeAction(ImeAction.Search)).performImeAction()
        waitFor("1 of 1")
        compose.waitForIdle()
        compose.onNode(hasText("faraway") and !hasImeAction(ImeAction.Search)).assertIsDisplayed()
    }

    @Test fun listNumbersAreNotCutOff() = open("wide.md", "Sample wide") {
        repeat(2) {
            listOf("99.", "100.").forEach { number ->
                // Not hasVisualOverflow: for short texts Compose compares with the room
                // that was available, not with the size it gave the text.
                val layout = layoutOf(compose.onNodeWithText(number))
                val needed = layout.multiParagraph.maxIntrinsicWidth
                assertTrue("$number needs $needed but got ${layout.size}", needed <= layout.size.width + 1)
            }
            repeat(6) { menu("Larger text") }
        }
    }

    @Test fun backClearsTheSelectionBeforeClosing() = open("notes.txt", "second line") { scenario ->
        waitUntilInFront(scenario)
        compose.onNodeWithText("second line", substring = true)
            .performTouchInput { longClick(androidx.compose.ui.geometry.Offset(60f, 20f)) }
        compose.waitForIdle()
        assertNotNull("Nothing was selected", waitForToolbarButton("Copy"))
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("second line", substring = true).assertIsDisplayed()
        compose.waitUntil(5_000) { findOnScreen("Copy") == null }
    }

    private fun menu(label: String) {
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText(label).performClick()
        compose.waitForIdle()
    }

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = ArrayList<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        compose.runOnIdle { action(layouts) }
        return layouts.first()
    }

    /** Number of the line of long.txt at the top of the screen. */
    private fun topLine(): Int {
        compose.waitForIdle()
        val nodes = compose.onAllNodes(hasText(" has enough words", substring = true))
        val index = nodes.fetchSemanticsNodes().withIndex()
            .filter { it.value.boundsInRoot.height > 0 }
            .minBy { it.value.boundsInRoot.top }.index
        val node = nodes[index].fetchSemanticsNode()
        val layout = layoutOf(nodes[index])
        val hidden = node.boundsInRoot.top - node.positionInRoot.y
        val end = layout.getLineEnd(layout.getLineForVerticalPosition(hidden + 1))
        val text = layout.layoutInput.text.text
        return Regex("Line (\\d+) ").findAll(text).last { it.range.first < end }.groupValues[1].toInt()
    }

    private fun assertNear(what: String, expected: Int) {
        val now = topLine()
        assertTrue("$what: moved from line $expected to $now", now in expected - 1..expected + 1)
    }

    @Test fun pressAndHoldSelectsAndCopyIsMarkedSensitive() = open("notes.txt", "second line") { scenario ->
        waitUntilInFront(scenario)
        val node = compose.onNodeWithText("second line", substring = true)
        node.performTouchInput { longClick(androidx.compose.ui.geometry.Offset(60f, 20f)) }
        compose.waitForIdle()
        // The floating toolbar belongs to the system, so find its button as a user would.
        val copy = waitForToolbarButton("Copy")
        assertNotNull("No Copy button after press and hold", copy)
        assertEquals("Share is offered", null, findOnScreen("Share"))
        InstrumentationRegistry.getInstrumentation().uiAutomation.run {
            copy!!.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        }
        var text: String? = null
        var sensitive = false
        compose.waitUntil(5_000) {
            scenario.onActivity { activity ->
                val clip = activity.getSystemService(ClipboardManager::class.java).primaryClip
                text = clip?.getItemAt(0)?.text?.toString()
                sensitive = clip?.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
            }
            !text.isNullOrEmpty()
        }
        assertTrue("copied '$text'", "# plain, not a heading\nsecond line".contains(text!!))
        assertTrue("clip is not marked sensitive", sensitive)
    }

    /**
     * The selection toolbar only shows while the app has window focus. On a slow
     * emulator Android's own "System UI isn't responding" dialog can cover the app,
     * so tap Wait on it. Only that dialog: if MyReader hangs, the test must fail.
     */
    private fun waitUntilInFront(scenario: ActivityScenario<MainActivity>) {
        val deadline = SystemClock.uptimeMillis() + 60_000
        while (SystemClock.uptimeMillis() < deadline) {
            var focused = false
            scenario.onActivity { focused = it.hasWindowFocus() }
            if (focused) return
            if (findOnScreen("System UI isn't responding", inApp = false) != null) {
                findOnScreen("Wait", inApp = false)?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            }
            Thread.sleep(500)
        }
        val windows = InstrumentationRegistry.getInstrumentation().uiAutomation.windows.map { it.title }
        throw AssertionError("MyReader never came to the front. Windows: $windows")
    }

    private fun waitForToolbarButton(label: String): android.view.accessibility.AccessibilityNodeInfo? {
        repeat(25) {
            findOnScreen(label)?.let { return it }
            Thread.sleep(200)
        }
        return null
    }

    /** [inApp] skips System UI, whose clipboard pop-up has its own Share button. */
    private fun findOnScreen(label: String, inApp: Boolean = true): android.view.accessibility.AccessibilityNodeInfo? {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        fun find(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) {
                return generateSequence(node) { it.parent }.firstOrNull { it.isClickable } ?: node
            }
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        return automation.windows.firstNotNullOfOrNull { window ->
            window.root?.takeUnless { inApp && it.packageName == "com.android.systemui" }?.let(::find)
        }
    }
}
