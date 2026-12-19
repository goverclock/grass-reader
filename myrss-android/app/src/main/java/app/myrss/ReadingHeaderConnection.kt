package app.myrss

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlin.math.abs

/** Decay only the header's share, leaving boundary velocity for the article list. */
suspend fun flingReadingHeader(velocity:Float,decay:DecayAnimationSpec<Float>,moveBy:(Float)->Float):Float {
    if(!velocity.isFinite()||abs(velocity)<1f) return 0f
    var previous=0f
    var remaining=velocity
    var moved=false
    AnimationState(initialValue=0f,initialVelocity=velocity).animateDecay(decay) {
        val delta=value-previous
        previous=value
        if(delta!=0f) {
            val consumed=moveBy(delta)
            if(consumed!=0f) moved=true
            remaining=this.velocity
            if(abs(delta-consumed)>.01f) cancelAnimation()
        }
    }
    return if(moved) velocity-remaining else 0f
}

class ReadingHeaderConnection(
    private val decay:DecayAnimationSpec<Float>,
    private val offset:()->Float,
    private val height:()->Float,
    private val update:(Float)->Unit,
    private val holdingRefresh:()->Boolean
):NestedScrollConnection {
    private var animation:Job?=null
    fun cancelFling() { animation?.cancel();animation=null }
    private fun moveBy(delta:Float):Float {
        val movement=ReadingHeaderScroll.move(offset(),height(),delta)
        update(movement.offset)
        return movement.consumed
    }
    override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset {
        if(source==NestedScrollSource.UserInput) cancelFling()
        if(available.y<0f&&holdingRefresh()) return Offset.Zero
        return Offset(0f,moveBy(available.y))
    }
    override suspend fun onPreFling(available:Velocity):Velocity {
        if(holdingRefresh()||ReadingHeaderScroll.move(offset(),height(),available.y).consumed==0f) return Velocity.Zero
        return coroutineScope {
            val job=currentCoroutineContext().job
            animation=job
            try { Velocity(0f,flingReadingHeader(available.y,decay,::moveBy)) }
            finally { if(animation===job) animation=null }
        }
    }
}
