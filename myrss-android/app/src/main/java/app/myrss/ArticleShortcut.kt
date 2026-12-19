package app.myrss

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.max

enum class ArticleShortcut { Favorite, MarkRead, MarkUnread }

data class ShortcutChange(val patch: JSONObject)

/** A velocity fling is never sufficient: the released item must cross this distance. */
fun requiredSwipeDistance(widthPx: Float, minimumPx: Float): Float =
    if(!widthPx.isFinite()||widthPx<=0f||!minimumPx.isFinite()||minimumPx<=0f) Float.POSITIVE_INFINITY
    else min(minimumPx,widthPx*.35f)

fun swipeDistanceReached(offsetPx: Float, widthPx: Float, minimumPx: Float): Boolean =
    offsetPx.isFinite() && abs(offsetPx)>=requiredSwipeDistance(widthPx,minimumPx)

/** Right-to-read retains its longer accidental-touch guard. */
fun requiredReadSwipeDistance(widthPx:Float,minimumPx:Float):Float =
    if(!widthPx.isFinite()||widthPx<=0f||!minimumPx.isFinite()||minimumPx<=0f) Float.POSITIVE_INFINITY
    else max(widthPx*.45f,minimumPx).coerceAtMost(widthPx*.8f)

/** Physical left/right retain their meaning even when Android uses an RTL layout. */
fun shortcutForSwipe(startToEnd: Boolean, rtl: Boolean,allMode:Boolean=false): ArticleShortcut =
    if (startToEnd != rtl) ArticleShortcut.MarkRead else if(allMode) ArticleShortcut.MarkUnread else ArticleShortcut.Favorite

/** Field-only patches keep reading position and changes from other devices intact. */
fun shortcutChange(article: Article, action: ArticleShortcut): ShortcutChange? = when (action) {
    ArticleShortcut.Favorite -> ShortcutChange(JSONObject().put("starred", !article.starred))
    ArticleShortcut.MarkRead -> if (article.read) null else ShortcutChange(
        JSONObject().put("read", true))
    ArticleShortcut.MarkUnread -> if (!article.read) null else ShortcutChange(JSONObject().put("read",false))
}
