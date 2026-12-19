package app.myrss

data class ArticleSwipeCommit(val article:Article,val action:ArticleShortcut)

/** One physical drag, one frozen action context, at most one commit on release. */
class ArticleSwipeGesture {
    var offset=0f
        private set
    private var article:Article?=null
    private var allMode=false
    private var travel=0f
    fun begin(article:Article,allMode:Boolean,initialOffset:Float=0f) {
        this.article=article;this.allMode=allMode
        travel=0f
        offset=if(initialOffset.isFinite()) initialOffset else 0f
    }
    fun drag(delta:Float,width:Float):Float {
        if(article==null||!delta.isFinite()||!width.isFinite()||width<=0f) return offset
        travel+=delta
        offset=(offset+delta).coerceIn(-width,width)
        return offset
    }
    fun ready(width:Float,minimum:Float,rightMinimum:Float=minimum):Boolean {
        val threshold=if(offset>0f) requiredReadSwipeDistance(width,rightMinimum) else requiredSwipeDistance(width,minimum)
        return article!=null&&kotlin.math.abs(offset)>=threshold&&kotlin.math.abs(travel)>=threshold
    }
    fun preview():ArticleShortcut? {
        if(article==null) return null
        if(offset==0f) return null
        // Offset is physical screen X, independent of the system's text direction.
        return shortcutForSwipe(offset>0f,false,allMode)
    }
    fun release(width:Float,minimum:Float,rightMinimum:Float=minimum):ArticleSwipeCommit? {
        val item=article ?: return null
        val action=preview()
        val commit=action!=null&&ready(width,minimum,rightMinimum)
        article=null
        return if(commit) ArticleSwipeCommit(item,action!!) else null
    }
    fun cancel() { article=null;offset=0f;travel=0f }
}
