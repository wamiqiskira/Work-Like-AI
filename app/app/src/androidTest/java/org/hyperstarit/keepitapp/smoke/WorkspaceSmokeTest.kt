package org.hyperstarit.keepitapp.smoke

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hyperstarit.keepitapp.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Exercise the real minified APK and keep screenshots from the actual Android renderer. */
@RunWith(AndroidJUnit4::class)
class WorkspaceSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) {
        compose.waitUntil(15000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        requireNotNull(instrumentation.uiAutomation.takeScreenshot()).useBitmap { bitmap ->
            File(dir, "work-like-ai-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private inline fun <T> Bitmap.useBitmap(block: (Bitmap) -> T): T = try { block(this) } finally { recycle() }

    @Test fun composer_floats_break_down_and_dictation() {
        waitFor("Start a new note")
        compose.onNodeWithText("Start a new note").performClick()
        compose.onNodeWithContentDescription("Record a voice note").assertExists()
        compose.onNodeWithText("Title").performTextInput("Plan the week")
        compose.onNodeWithContentDescription("Break into smaller steps").assertExists()
        compose.onNodeWithContentDescription("Save and close").performClick()
        waitFor("Start a project")
    }

    @Test fun create_edit_and_reopen_a_project() {
        // Projects are the app's home; notes live in the bottom bar's Device notes tab.
        waitFor("Start a project")
        screenshot("home-dark")
        compose.onNodeWithText("You").performClick()
        compose.onNodeWithContentDescription("Dark appearance").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Reduce motion").performScrollTo().performClick()
        compose.onNodeWithText("Projects").performClick()
        waitFor("Start a project")
        screenshot("home-light")

        compose.onNodeWithText("Start a project").performClick()
        waitFor("Project name")
        compose.onNodeWithText("Project name").performTextInput("Build a small garden")
        compose.onNodeWithText("What's it about? (optional)").performTextInput("Create a quiet green corner on the balcony.")
        screenshot("project-brief")
        compose.onNodeWithText("Create project").performScrollTo().performClick()
        waitFor("The breakdown")
        compose.onNodeWithText(" Add task").performClick()
        waitFor("What needs to happen?")
        compose.onNodeWithText("What needs to happen?").performTextInput("Choose a sunny spot")
        compose.onNodeWithText("Add task").performClick()
        waitFor("Choose a sunny spot")
        compose.onAllNodesWithText("Choose a sunny spot").onLast().performClick()
        // The task sheet opens over the project; its fields arrive a moment after the tap.
        waitFor("Your working notes")
        compose.onNodeWithText("Your working notes").performTextInput("The south-facing corner gets morning light.")
        compose.onNodeWithText("Save changes").performScrollTo().performClick()
        waitFor("The breakdown")
        screenshot("project")

        compose.activityRule.scenario.recreate()
        waitFor("The breakdown")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Start a project")
        compose.onNodeWithText("Build a small garden").performScrollTo().performClick()
        waitFor("Choose a sunny spot")
        compose.onAllNodesWithText("Choose a sunny spot").onLast().performClick()
        compose.onNodeWithText("The south-facing corner gets morning light.").assertExists()
        screenshot("task-notes")
        compose.onNodeWithText("Save changes").performScrollTo().performClick()
        compose.onNodeWithText("You").performClick()
        compose.onNodeWithText("Explore plans").performScrollTo().performClick()
        waitFor("Small price.\nMore possibility.")
        screenshot("plans")
        // The tiers are lazy list items, so the Pro card is not composed until scrolled to.
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("300"))
        screenshot("pro-plan")
    }
}
