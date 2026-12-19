package app.myrss

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Outline
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import kotlin.math.roundToInt

const val ACTION_READER_RETURN="app.myrss.RETURN_TO_READER"
private const val ACTION_CLOSE_BUBBLE="app.myrss.CLOSE_READER_BUBBLE"
private const val EXTRA_ACCOUNT="reader_account"
private const val EXTRA_ARTICLE="reader_article"
private const val EXTRA_PROGRESS="reader_progress"

fun Intent.withReaderTarget(target:ReaderReturnTarget):Intent=apply {
    putExtra(EXTRA_ACCOUNT,target.account);putExtra(EXTRA_ARTICLE,target.articleId);putExtra(EXTRA_PROGRESS,target.progress)
}
fun Intent.readerTarget():ReaderReturnTarget?=readerReturnTarget(
    getStringExtra(EXTRA_ACCOUNT),getStringExtra(EXTRA_ARTICLE),getFloatExtra(EXTRA_PROGRESS,0f))

fun startReaderReturnBubble(context:Context,target:ReaderReturnTarget):Boolean {
    if(!Settings.canDrawOverlays(context)) return false
    return runCatching {
        context.startForegroundService(Intent(context,ReaderReturnService::class.java).withReaderTarget(target))
        true
    }.getOrDefault(false)
}
fun stopReaderReturnBubble(context:Context) { context.stopService(Intent(context,ReaderReturnService::class.java)) }

/** Runs only during an explicit trip to an original article; never starts at boot. */
class ReaderReturnService:Service() {
    private val overlayContext:Context by lazy {
        if(Build.VERSION.SDK_INT>=30) {
            val display=getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,null)
        } else this
    }
    private val windows by lazy { overlayContext.getSystemService(WindowManager::class.java) }
    private var bubble:View?=null
    private var target:ReaderReturnTarget?=null
    private var params:WindowManager.LayoutParams?=null
    private var edgeAnimation:ValueAnimator?=null
    private val positionPrefs by lazy { getSharedPreferences("reader_bubble_position",Context.MODE_PRIVATE) }
    private var placement:BubblePlacement?=null
    private fun rememberedPlacement():BubblePlacement = placement ?: BubblePlacement(
        positionPrefs.getBoolean("dock_right",true),positionPrefs.getFloat("height_fraction",.55f)
    ).also { placement=it }
    private fun savePlacement(value:BubblePlacement) {
        placement=value
        positionPrefs.edit().putBoolean("dock_right",value.dockOnRight)
            .putFloat("height_fraction",value.heightFraction).apply()
    }
    private fun dp(value:Int)=(value*overlayContext.resources.displayMetrics.density).roundToInt()
    private fun returnIntent()=Intent(this,MainActivity::class.java).apply {
        action=ACTION_READER_RETURN
        flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        target?.let { withReaderTarget(it) }
    }
    private fun returnToReader() {
        try { startActivity(returnIntent());stopSelf() }
        catch(_:Exception) { Toast.makeText(this,"暂时无法返回，请从最近任务打开 grass",Toast.LENGTH_SHORT).show() }
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==ACTION_CLOSE_BUBBLE) { stopSelf();return START_NOT_STICKY }
        target=intent?.readerTarget()
        if(target==null||!Settings.canDrawOverlays(this)) { stopSelf();return START_NOT_STICKY }
        try {
            val manager=getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel("reader_return","返回阅读悬浮球",NotificationManager.IMPORTANCE_LOW))
            val pendingFlags=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val back=PendingIntent.getActivity(this,810,returnIntent(),pendingFlags)
            val close=PendingIntent.getService(this,811,Intent(this,ReaderReturnService::class.java).setAction(ACTION_CLOSE_BUBBLE),pendingFlags)
            val notification=Notification.Builder(this,"reader_return")
                .setSmallIcon(R.drawable.ic_reader_return).setContentTitle("返回 grass 阅读")
                .setContentText("点击 grass 图标返回刚才的文章，拖动后自动贴边")
                .setContentIntent(back).setOngoing(true).setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(Notification.Action.Builder(null,"关闭悬浮球",close).build()).build()
            if(Build.VERSION.SDK_INT>=34) startForeground(810,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(810,notification)
            if(bubble==null) showBubble()
        } catch(_:Exception) {
            Toast.makeText(this,"系统未允许显示悬浮球，可以从最近任务返回 grass",Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun screenSize():Pair<Int,Int> {
        if(Build.VERSION.SDK_INT>=30) {
            val metrics=windows.currentWindowMetrics
            val insets=metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return (metrics.bounds.width()-insets.left-insets.right) to (metrics.bounds.height()-insets.top-insets.bottom)
        }
        return overlayContext.resources.displayMetrics.widthPixels to overlayContext.resources.displayMetrics.heightPixels
    }
    private fun moveBubble(x:Int,y:Int) {
        val view=bubble ?: return
        val p=params ?: return
        val (width,height)=screenSize()
        val next=boundedBubblePosition(x,y,width,height,p.width,p.height)
        p.x=next.x;p.y=next.y
        runCatching { windows.updateViewLayout(view,p) }.onFailure { stopSelf() }
    }
    private fun showBubble() {
        val back=ImageView(overlayContext).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType=ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6),dp(6),dp(6),dp(6))
            setBackgroundColor(getColor(R.color.ic_launcher_background))
            outlineProvider=object:ViewOutlineProvider() {
                override fun getOutline(view:View,outline:Outline) { outline.setOval(0,0,view.width,view.height) }
            }
            clipToOutline=true
            contentDescription="返回 grass 刚才的文章，可拖动位置"
            setOnClickListener { returnToReader() }
        }
        val p=WindowManager.LayoutParams(dp(40),dp(40),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT).apply {
            // Coordinates and the saved edge are physical, including on RTL devices.
            gravity=Gravity.TOP or Gravity.LEFT
            val (screenWidth,screenHeight)=screenSize()
            val saved=rememberedPlacement().position(screenWidth,screenHeight,width,height)
            x=saved.x;y=saved.y
        }
        var downX=0f;var downY=0f;var startX=0;var startY=0
        var drag=BubbleDrag(ViewConfiguration.get(overlayContext).scaledTouchSlop.toFloat())
        back.setOnTouchListener { view,event ->
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    edgeAnimation?.cancel();edgeAnimation=null
                    downX=event.rawX;downY=event.rawY;startX=p.x;startY=p.y
                    drag=BubbleDrag(ViewConfiguration.get(overlayContext).scaledTouchSlop.toFloat());true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx=event.rawX-downX;val dy=event.rawY-downY
                    if(drag.move(dx,dy)) moveBubble(startX+dx.roundToInt(),startY+dy.roundToInt())
                    true
                }
                MotionEvent.ACTION_UP -> { if(drag.dragging) snapToEdge() else view.performClick();true }
                MotionEvent.ACTION_CANCEL -> { restorePlacement();true }
                else -> true
            }
        }
        windows.addView(back,p);bubble=back;params=p
        moveBubble(p.x,p.y)
    }
    private fun snapToEdge(animate:Boolean=true) {
        edgeAnimation?.cancel();edgeAnimation=null
        val p=params ?: return
        val (width,height)=screenSize()
        val target=snappedBubblePosition(p.x,p.y,width,height,p.width,p.height)
        // Persist the final dock before animating; an immediate return/service stop must keep it.
        savePlacement(rememberedPlacement().movedTo(target.x,target.y,width,height,p.width,p.height))
        if(!animate||target.x==p.x) { moveBubble(target.x,target.y);return }
        edgeAnimation=ValueAnimator.ofInt(p.x,target.x).apply {
            duration=180;interpolator=DecelerateInterpolator()
            addUpdateListener { moveBubble(it.animatedValue as Int,target.y) }
            start()
        }
    }
    private fun restorePlacement() {
        edgeAnimation?.cancel();edgeAnimation=null
        params?.let { p ->
            val (width,height)=screenSize()
            val saved=rememberedPlacement().position(width,height,p.width,p.height)
            moveBubble(saved.x,saved.y)
        }
    }
    override fun onConfigurationChanged(newConfig:Configuration) {
        super.onConfigurationChanged(newConfig)
        restorePlacement()
    }
    override fun onTaskRemoved(rootIntent:Intent?) { stopSelf() }
    override fun onDestroy() {
        edgeAnimation?.cancel();edgeAnimation=null
        bubble?.let { runCatching { windows.removeView(it) } };bubble=null;params=null
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()
    }
    override fun onBind(intent:Intent?):IBinder?=null
}
