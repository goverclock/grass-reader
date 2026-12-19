package app.myrss

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w400dp-h840dp-mdpi")
class ReadingSwipeUiTest {
    @get:Rule val compose=createComposeRule()
    private lateinit var model:ReaderModel
    private lateinit var repo:Repository
    private val id="swipe-ui-fixture"
    private val title="左滑未读界面回归文章"
    private val direction=mutableStateOf(LayoutDirection.Ltr)
    private val feedback=mutableListOf<HapticFeedbackType>()
    private val haptics=object:HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType:HapticFeedbackType) { feedback.add(hapticFeedbackType) }
    }

    @Before fun fixture() {
        val app=RuntimeEnvironment.getApplication() as MyRssApp
        repo=app.repo
        runBlocking { repo.mutex.lock() }
        Repository::class.java.getDeclaredField("session").apply { isAccessible=true }.set(repo,Session("https://example.invalid/","fixture","unused-test-token"))
        val store=Repository::class.java.getDeclaredField("store").apply { isAccessible=true }.get(repo) as LocalStore
        store.transaction { db ->
            store.put(db,JSONObject().put("kind","article").put("id",id).put("rev",1).put("data",JSONObject().put("title",title).put("body_text","fixture")))
            store.queue("read_state",id,JSONObject().put("read",true))
        }
        repo.refresh()
        model=ReaderModel(app)
        compose.setContent { CompositionLocalProvider(LocalLayoutDirection provides direction.value,LocalHapticFeedback provides haptics) { MaterialTheme(colorScheme=grassColorScheme(false,"warm")) { MyRss(model,false) } } }
        compose.waitForIdle()
        // Swipe regressions exercise the All filter; a fresh launch now opens Unread.
        compose.onNodeWithText("未读").assertIsSelected()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.onNodeWithText("全部").performClick()
        compose.waitForIdle()
    }

    @After fun close() {
        if(::model.isInitialized) model.viewModelScope.cancel()
        if(::repo.isInitialized&&repo.mutex.isLocked) repo.mutex.unlock()
    }

    @Test fun shortLeftThumbStrokeCommitsAndOnlySignalsOnce() {
        compose.onNodeWithText(title).performTouchInput {
            down(center+Offset(25f,0f))
            moveBy(Offset(-32f,0f))
            moveBy(Offset(-24f,0f))
            moveBy(Offset(-8f,0f))
        }
        compose.runOnIdle {
            assertTrue(repo.state.value.articles.single { it.id==id }.read)
            assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate),feedback)
        }
        compose.onRoot().performTouchInput { up() }
        compose.waitUntil(5000) { !repo.state.value.articles.single { it.id==id }.read }
        compose.waitForIdle()
        assertNull(model.selected)
        assertEquals(1,feedback.size)
    }

    @Test fun mostlyVerticalMotionDoesNotChangeReadStateOrSignal() {
        compose.onNodeWithText(title).performTouchInput {
            swipe(center+Offset(8f,20f),center+Offset(-8f,-50f),durationMillis=300)
        }
        compose.waitForIdle()
        assertTrue(repo.state.value.articles.single { it.id==id }.read)
        assertTrue(feedback.isEmpty())
        assertNull(model.selected)
    }

    @Test fun reachingTheThresholdThenReturningCancelsWithoutRepeatedBuzzing() {
        compose.onNodeWithText(title).performTouchInput {
            down(center+Offset(25f,0f))
            moveBy(Offset(-64f,0f))
            moveBy(Offset(48f,0f))
            up()
        }
        compose.waitForIdle()
        assertTrue(repo.state.value.articles.single { it.id==id }.read)
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate),feedback)
        assertNull(model.selected)
    }

    @Test fun allListPhysicalLeftSwipeUpdatesTheLocalUnreadState() {
        assertTrue(repo.state.value.articles.single { it.id==id }.read)
        compose.onNodeWithText(title).performTouchInput {
            swipe(center+Offset(40f,0f),center-Offset(80f,0f),durationMillis=400)
        }
        compose.waitUntil(5000) { !repo.state.value.articles.single { it.id==id }.read }
        compose.onNodeWithText("未读 · 发布时间未核实",substring=true).assertIsDisplayed()
        assertNull(model.selected)
        assertTrue(repo.mutex.isLocked)
    }

    @Test fun allListDoesNotChangeLeftActionToFavoriteForUnreadRows() {
        compose.runOnIdle { runBlocking { repo.readState(repo.state.value.articles.single { it.id==id },JSONObject().put("read",false)) } }
        compose.waitForIdle()
        compose.onNodeWithText(title).performTouchInput { down(center+Offset(40f,0f));moveBy(Offset(-120f,0f)) }
        try { compose.onNodeWithText("已是未读").assertIsDisplayed() }
        finally { compose.onRoot().performTouchInput { up() } }
        assertFalse(repo.state.value.articles.single { it.id==id }.read)
    }

    @Test fun physicalLeftDragMovesTheCardLeftInRtlLayoutsToo() {
        compose.runOnIdle { direction.value=LayoutDirection.Rtl }
        compose.waitForIdle()
        val before=compose.onNodeWithText(title).getUnclippedBoundsInRoot().left.value
        compose.onNodeWithText(title).performTouchInput { down(center+Offset(40f,0f));moveBy(Offset(-120f,0f)) }
        val after=compose.onNodeWithText(title).getUnclippedBoundsInRoot().left.value
        try { assertTrue("Left drag moved from $before to $after",after<before) }
        finally { compose.onRoot().performTouchInput { up() } }
        compose.waitUntil(5000) { !repo.state.value.articles.single { it.id==id }.read }
    }
}
