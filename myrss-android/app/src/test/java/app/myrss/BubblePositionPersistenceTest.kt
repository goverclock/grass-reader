package app.myrss

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w400dp-h840dp-mdpi")
class BubblePositionPersistenceTest {
    private fun show(service:ReaderReturnService) {
        ReaderReturnService::class.java.getDeclaredMethod("showBubble").apply { isAccessible=true }.invoke(service)
    }
    private fun params(service:ReaderReturnService)=ReaderReturnService::class.java.getDeclaredField("params")
        .apply { isAccessible=true }.get(service) as WindowManager.LayoutParams
    private fun view(service:ReaderReturnService)=ReaderReturnService::class.java.getDeclaredField("bubble")
        .apply { isAccessible=true }.get(service) as View
    @Test fun aSystemCanceledDragDoesNotOverwriteTheRememberedPosition() {
        val prefs=RuntimeEnvironment.getApplication().getSharedPreferences("reader_bubble_position",Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("dock_right",false).putFloat("height_fraction",.25f).commit()
        val controller=Robolectric.buildService(ReaderReturnService::class.java).create()
        try {
            show(controller.get())
            val originalY=params(controller.get()).y
            val bubble=view(controller.get())
            val down=MotionEvent.obtain(0,0,MotionEvent.ACTION_DOWN,20f,100f,0)
            val move=MotionEvent.obtain(0,20,MotionEvent.ACTION_MOVE,300f,220f,0)
            val cancel=MotionEvent.obtain(0,40,MotionEvent.ACTION_CANCEL,300f,220f,0)
            try { bubble.dispatchTouchEvent(down);bubble.dispatchTouchEvent(move);bubble.dispatchTouchEvent(cancel) }
            finally { down.recycle();move.recycle();cancel.recycle() }
            assertEquals(0,params(controller.get()).x)
            assertEquals(originalY,params(controller.get()).y)
            assertFalse(prefs.getBoolean("dock_right",true))
            assertEquals(.25f,prefs.getFloat("height_fraction",0f),0f)
        } finally { controller.destroy() }
    }

    @Test fun releasingAndImmediatelyRecreatingTheServiceRestoresTheDockEvenBeforeAnimationFinishes() {
        RuntimeEnvironment.getApplication().getSharedPreferences("reader_bubble_position",Context.MODE_PRIVATE).edit().clear().commit()
        val first=Robolectric.buildService(ReaderReturnService::class.java).create()
        var savedY=0
        try {
            show(first.get())
            val bubble=view(first.get())
            val down=MotionEvent.obtain(0,0,MotionEvent.ACTION_DOWN,300f,100f,0)
            val move=MotionEvent.obtain(0,20,MotionEvent.ACTION_MOVE,20f,220f,0)
            val up=MotionEvent.obtain(0,40,MotionEvent.ACTION_UP,20f,220f,0)
            try {
                bubble.dispatchTouchEvent(down);bubble.dispatchTouchEvent(move)
                savedY=params(first.get()).y
                bubble.dispatchTouchEvent(up)
            } finally { down.recycle();move.recycle();up.recycle() }
        } finally { first.destroy() }
        val second=Robolectric.buildService(ReaderReturnService::class.java).create()
        try {
            show(second.get())
            assertEquals(0,params(second.get()).x)
            assertEquals(savedY,params(second.get()).y)
        } finally { second.destroy() }
    }
}
