package app.myrss

data class ReadingHeaderMovement(val offset:Float,val consumed:Float)

/** Move one pixel per scroll pixel; pass movement beyond either edge to the list. */
object ReadingHeaderScroll {
    fun move(offset:Float,height:Float,deltaY:Float):ReadingHeaderMovement {
        val limit=if(height.isFinite()) height.coerceAtLeast(0f) else 0f
        if(limit==0f) return ReadingHeaderMovement(0f,0f)
        val start=(if(offset.isFinite()) offset else 0f).coerceIn(-limit,0f)
        if(!deltaY.isFinite()||deltaY==0f) return ReadingHeaderMovement(start,0f)
        val end=(start+deltaY).coerceIn(-limit,0f)
        return ReadingHeaderMovement(end,end-start)
    }
}
