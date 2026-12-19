package app.myrss

import kotlin.math.hypot
import kotlin.math.roundToInt

/** No password, token or original URL is carried by the return shortcut. */
data class ReaderReturnTarget(val account:String,val articleId:String,val progress:Float)

fun readerAccountKey(base:String,user:String)=sha256(base+"\n"+user)

fun readerReturnTarget(account:String?,articleId:String?,progress:Float):ReaderReturnTarget? {
    if(account==null||!account.matches(Regex("[a-f0-9]{64}"))||articleId.isNullOrBlank()||
        articleId.length>512||articleId.any { it.isISOControl() }) return null
    return ReaderReturnTarget(account,articleId,if(progress.isFinite()) progress.coerceIn(0f,1f) else 0f)
}

data class BubblePosition(val x:Int,val y:Int)
fun boundedBubblePosition(x:Int,y:Int,screenWidth:Int,screenHeight:Int,bubbleWidth:Int,bubbleHeight:Int)=
    BubblePosition(x.coerceIn(0,(screenWidth-bubbleWidth).coerceAtLeast(0)),
        y.coerceIn(0,(screenHeight-bubbleHeight).coerceAtLeast(0)))

fun snappedBubblePosition(x:Int,y:Int,screenWidth:Int,screenHeight:Int,bubbleWidth:Int,bubbleHeight:Int):BubblePosition {
    val bounded=boundedBubblePosition(x,y,screenWidth,screenHeight,bubbleWidth,bubbleHeight)
    val right=(screenWidth-bubbleWidth).coerceAtLeast(0)
    return bounded.copy(x=if(bounded.x<=right/2) 0 else right)
}

/** Store an edge and a height fraction, so a different screen size cannot strand the bubble. */
data class BubblePlacement(val dockOnRight:Boolean=true,val heightFraction:Float=.55f) {
    fun position(screenWidth:Int,screenHeight:Int,bubbleWidth:Int,bubbleHeight:Int):BubblePosition {
        val horizontalRange=(screenWidth-bubbleWidth).coerceAtLeast(0)
        val verticalRange=(screenHeight-bubbleHeight).coerceAtLeast(0)
        val fraction=if(heightFraction.isFinite()) heightFraction.coerceIn(0f,1f) else .55f
        return BubblePosition(if(dockOnRight) horizontalRange else 0,(fraction*verticalRange).roundToInt())
    }
    fun movedTo(x:Int,y:Int,screenWidth:Int,screenHeight:Int,bubbleWidth:Int,bubbleHeight:Int):BubblePlacement {
        val point=snappedBubblePosition(x,y,screenWidth,screenHeight,bubbleWidth,bubbleHeight)
        val horizontalRange=(screenWidth-bubbleWidth).coerceAtLeast(0)
        val verticalRange=(screenHeight-bubbleHeight).coerceAtLeast(0)
        // A temporary zero-size area must not overwrite a real position chosen by the user.
        return BubblePlacement(if(horizontalRange>0) point.x>0 else dockOnRight,
            if(verticalRange>0) point.y.toFloat()/verticalRange else heightFraction)
    }
}

/** Once a drag starts, returning near the starting point must not turn it into a tap. */
class BubbleDrag(private val slop:Float) {
    var dragging=false
        private set
    fun move(dx:Float,dy:Float):Boolean {
        if(dx.isFinite()&&dy.isFinite()&&hypot(dx,dy)>slop.coerceAtLeast(0f)) dragging=true
        return dragging
    }
}
