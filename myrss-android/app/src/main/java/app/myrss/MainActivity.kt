package app.myrss

import android.app.Application
import android.content.Intent
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.ByteArrayInputStream
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.roundToInt

class ReaderModel(app: Application) : AndroidViewModel(app) {
    val repo=(app as MyRssApp).repo
    var busy by mutableStateOf(false)
    var refreshing by mutableStateOf(false)
    var notice by mutableStateOf("")
    var selected by mutableStateOf<String?>(null)
    var pendingReaderReturn by mutableStateOf<ReaderReturnTarget?>(null)
    var returnedReaderPosition by mutableStateOf<ReaderReturnTarget?>(null)
    var localReady by mutableStateOf(false)
    private val prefs=app.getSharedPreferences("display",0)
    var theme by mutableStateOf(prefs.getString("theme","system")!!)
    var palette by mutableStateOf(lightTheme(prefs.getString("palette","warm").orEmpty()).key)
    var fontSize by mutableFloatStateOf(prefs.getFloat("font",18f))
    var returnBubble by mutableStateOf(prefs.getBoolean("return_bubble",true))
    init { run { repo.mutex.withLock { repo.refresh() };withContext(Dispatchers.Main) { localReady=true };repo.sync() } }
    fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            busy=true
            try { withContext(Dispatchers.IO) { block() } }
            catch(e: kotlinx.coroutines.CancellationException) { throw e }
            catch(e: Exception) { notice=safeError(e) }
            finally { busy=false }
        }
    }
    fun displayTheme(value:String) { theme=value;prefs.edit().putString("theme",value).apply() }
    fun palette(value:String) { palette=lightTheme(value).key;prefs.edit().putString("palette",palette).apply();displayTheme("light") }
    fun size(value:Float) { fontSize=value;prefs.edit().putFloat("font",value).apply() }
    fun returnBubble(value:Boolean) {
        returnBubble=value;prefs.edit().putBoolean("return_bubble",value).apply()
        if(!value) stopReaderReturnBubble(getApplication())
    }
    fun edit(kind:String,id:String,data:JSONObject,deleted:Boolean=false) = run {
        repo.edit(kind,id,data,deleted)
        repo.sync(fetchFeeds=kind=="subscription"&&!deleted)
    }
    fun mark(article:Article,patch:JSONObject) = run { repo.readState(article,patch) }
    fun refreshFromServer() {
        // Queue behind automatic sync rather than losing the explicit request to upload reading state.
        if(refreshing||repo.state.value.session==null) return
        refreshing=true
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { repo.sync(includeReadingState=true) } }
            catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(e:Exception) { notice=safeError(e) }
            finally { refreshing=false }
        }
    }
    fun open(article:Article) { returnedReaderPosition=null;selected=article.id;if(!article.read) mark(article,JSONObject().put("read",true)) }
    fun returnToArticle(article:Article,target:ReaderReturnTarget) {
        returnedReaderPosition=target;selected=article.id
        if(!article.read) mark(article,JSONObject().put("read",true))
    }
    fun close(article:Article,progress:Float) { selected=null;mark(article,JSONObject().put("progress",progress.coerceIn(0f,1f))) }
}
class MainActivity : ComponentActivity() {
    private val readerModel by lazy { ViewModelProvider(this)[ReaderModel::class.java] }
    private fun acceptReaderReturn(intent:Intent?) {
        if(intent?.action==ACTION_READER_RETURN) {
            readerModel.pendingReaderReturn=intent.readerTarget()
            intent.action=null
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState);enableEdgeToEdge()
        acceptReaderReturn(intent)
        setContent {
            val model=readerModel
            val dark=when(model.theme) { "dark"->true;"light"->false;else->isSystemInDarkTheme() }
            val palette=grassColorScheme(dark,model.palette)
            MaterialTheme(colorScheme=palette) { MyRss(model,dark) }
        }
    }
    override fun onNewIntent(intent:Intent) { super.onNewIntent(intent);setIntent(intent);acceptReaderReturn(intent);stopReaderReturnBubble(this) }
    override fun onStart() { stopReaderReturnBubble(this);super.onStart() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun MyRss(model:ReaderModel,dark:Boolean) {
    val snapshot by model.repo.state.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var reconnect by remember { mutableStateOf(false) }
    var readingHeaderReset by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(model.pendingReaderReturn,snapshot.session,snapshot.articles,model.localReady) {
        val target=model.pendingReaderReturn ?: return@LaunchedEffect
        if(!model.localReady) return@LaunchedEffect
        model.pendingReaderReturn=null
        val session=snapshot.session
        if(session==null||target.account!=readerAccountKey(session.base,session.user)) {
            model.notice="请先连接到刚才阅读文章的账号"
        } else {
            val item=snapshot.articles.firstOrNull { it.id==target.articleId }
            if(item!=null) model.returnToArticle(item,target) else model.notice="刚才的文章已不在本机列表中"
        }
    }
    // The reading list leaves composition while the article is open. Keep its saved
    // state above that branch so filters and scroll positions survive the return.
    val readingState=rememberSaveableStateHolder()
    val article=snapshot.articles.firstOrNull { it.id==model.selected }
    val snack=remember { SnackbarHostState() }
    val shortcutScope=rememberCoroutineScope()
    val shortcutPending=remember { mutableStateMapOf<String,Boolean>() }
    fun shortcut(item:Article,action:ArticleShortcut) {
        val current=model.repo.state.value.articles.firstOrNull { it.id==item.id } ?: return
        val change=shortcutChange(current,action) ?: return
        if(model.repo.state.value.session==null) return
        if(shortcutPending.containsKey(item.id)) return
        shortcutPending[item.id]=true
        shortcutScope.launch {
            try {
                withContext(Dispatchers.IO) { model.repo.readState(current,change.patch) }
                shortcutPending.remove(item.id)
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(e:Exception) { model.notice=safeError(e) }
            finally { shortcutPending.remove(item.id) }
        }
    }
    LaunchedEffect(model.notice) { if(model.notice.isNotBlank()) { snack.showSnackbar(model.notice);model.notice="" } }
    if(article!=null) { ReaderScreen(model,article,dark);return }
    if(snapshot.session==null || reconnect) {
        LoginScreen(model,snapshot.session,onDone={reconnect=false})
        if(reconnect) BackHandler { reconnect=false }
        return
    }
    Scaffold(snackbarHost={SnackbarHost(snack)},topBar={
        Column(Modifier.statusBarsPadding()) {
            if(tab!=0) {
                TopAppBar(title={ Column { Text("grass",fontWeight=FontWeight.Bold);Text(when(tab){0->"阅读";1->"订阅与分组";else->"连接与采集"},style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) } },
                    windowInsets=WindowInsets(0,0,0,0),
                    actions={TextButton(onClick=model::refreshFromServer,enabled=!snapshot.syncing&&!model.busy&&!model.refreshing){Text(if(snapshot.syncing||model.refreshing) "同步中" else "同步")}})
            }
        }
    },bottomBar={
        NavigationBar {
            listOf("阅读" to "◉","订阅" to "☷","设置" to "⚙").forEachIndexed { index,(title,icon)->
                NavigationBarItem(selected=tab==index,onClick={tab=index;if(index==0) readingHeaderReset++},icon={Text(icon)},label={Text(title)})
            }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if(snapshot.syncing||model.busy||model.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            when(tab) {
                0->readingState.SaveableStateProvider("reading:${snapshot.session?.base}:${snapshot.session?.user}") {
                    ReadingList(model,snapshot,::shortcut,readingHeaderReset)
                }
                1->Subscriptions(model,snapshot)
                else->Settings(model,snapshot,onLogin={reconnect=true})
            }
        }
    }
}

@Composable fun LoginScreen(model:ReaderModel,current:Session?,onDone:()->Unit) {
    var server by remember { mutableStateOf(current?.base ?: DEFAULT_BASE) }
    var username by remember { mutableStateOf(current?.user ?: "goverclock") }
    var password by remember { mutableStateOf("") }
    val snapshot by model.repo.state.collectAsState()
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=26.dp),verticalArrangement=Arrangement.Center) {
        Text("grass",style=MaterialTheme.typography.displaySmall,fontWeight=FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text("连接你的服务器，恢复订阅与阅读进度。",color=MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(server,{server=it},label={Text("服务器地址")},singleLine=true,modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(username,{username=it},label={Text("grass 用户名")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(password,{password=it},label={Text("grass 密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
        Spacer(Modifier.height(20.dp))
        Button(enabled=!model.busy&&password.isNotBlank()&&username.isNotBlank(),modifier=Modifier.fillMaxWidth(),onClick={
            val credential=password;password=""
            model.run {
                model.repo.login(server,username,credential)
                withContext(Dispatchers.Main) { onDone() }
                model.repo.sync()
            }
        }) { Text(if(model.busy) "正在连接…" else "连接并同步") }
        if(model.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=10.dp))
        if(model.notice.isNotBlank()) Text(model.notice,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(top=12.dp))
        if(snapshot.message.isNotBlank()&&snapshot.session==null) Text(snapshot.message,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(top=12.dp))
        if(snapshot.session!=null) TextButton(onClick=onDone) { Text("返回离线内容") }
        Spacer(Modifier.height(20.dp))
        Text("使用服务器为你生成的 grass 密码。此连接已内置指定服务器的公开证书；账号会话保存在 Android 密钥库加密保护的本地存储中。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ReadingList(model:ReaderModel,snapshot:Snapshot,onShortcut:(Article,ArticleShortcut)->Unit,headerReset:Int) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf("unread") }
    val listState=rememberLazyListState()
    val pullState=rememberPullToRefreshState()
    val headerOffset=rememberSaveable { mutableFloatStateOf(0f) }
    val headerHeight=remember { mutableIntStateOf(0) }
    var lastHeaderReset by rememberSaveable { mutableIntStateOf(headerReset) }
    val headerDecay=rememberSplineBasedDecay<Float>()
    val scrollConnection=remember(headerDecay) {
        ReadingHeaderConnection(headerDecay,{headerOffset.floatValue},{headerHeight.intValue.toFloat()},
            {headerOffset.floatValue=it},{pullState.distanceFraction>0f&&!model.refreshing})
    }
    DisposableEffect(scrollConnection) { onDispose { scrollConnection.cancelFling() } }
    val groups=snapshot.groups.associate { it.getString("id") to it.getJSONObject("data").getString("title") }
    val shown=snapshot.articles.filter { article ->
        (category.isBlank()||article.category==category) && (mode!="unread"||!article.read) && (mode!="starred"||article.starred) &&
            (query.isBlank()||(article.title+article.author+article.data.optString("body_text")).contains(query,true))
    }
    LaunchedEffect(headerReset,shown.isEmpty()) {
        if(shown.isEmpty()||lastHeaderReset!=headerReset) { scrollConnection.cancelFling();headerOffset.floatValue=0f }
        lastHeaderReset=headerReset
    }
    Column(Modifier.fillMaxSize().nestedScroll(scrollConnection).pointerInput(scrollConnection) {
        awaitPointerEventScope {
            while(true) {
                val event=awaitPointerEvent(PointerEventPass.Initial)
                if(event.changes.any { it.changedToDownIgnoreConsumed() }) scrollConnection.cancelFling()
            }
        }
    }) {
        // Measure the full header independently of its visible height. Reading the
        // offset during layout avoids recomposing article rows on every drag frame.
        Layout(modifier=Modifier.fillMaxWidth().clipToBounds(),content={ Column {
            TopAppBar(title={Column { Text("grass",fontWeight=FontWeight.Bold);Text("阅读",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) }},
                windowInsets=WindowInsets(0,0,0,0),
                actions={TextButton(onClick=model::refreshFromServer,enabled=!snapshot.syncing&&!model.busy&&!model.refreshing){Text(if(snapshot.syncing||model.refreshing) "同步中" else "同步")}})
            OutlinedTextField(query,{query=it},placeholder={Text("搜索标题、作者或正文")},singleLine=true,shape=RoundedCornerShape(12.dp),
                trailingIcon=if(query.isNotEmpty()) { { IconButton(onClick={query=""},modifier=Modifier.semantics { contentDescription="清空搜索" }) { Text("×",style=MaterialTheme.typography.titleLarge) } } } else null,
                modifier=Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp))
            LazyRow(contentPadding=PaddingValues(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                item { FilterChip(selected=category.isBlank(),onClick={category=""},label={Text("全部分类")}) }
                items(snapshot.groups,key={it.getString("id")}) { group -> val id=group.getString("id");FilterChip(selected=category==id,onClick={category=id},label={Text(groups[id].orEmpty())}) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("all" to "全部","unread" to "未读","starred" to "收藏").forEach { (id,label)->FilterChip(selected=mode==id,onClick={mode=id},label={Text(label)}) }
                Spacer(Modifier.weight(1f));Text("${shown.size} 条",style=MaterialTheme.typography.labelMedium)
            }
        } }) { measurables,constraints ->
            val header=measurables.single().measure(constraints.copy(minHeight=0,maxHeight=Constraints.Infinity))
            headerHeight.intValue=header.height
            val offset=headerOffset.floatValue.coerceIn(-header.height.toFloat(),0f).roundToInt()
            layout(header.width,constraints.constrainHeight(header.height+offset)) { header.placeRelative(0,offset) }
        }
        // The outer header consumes its expansion first; the refresh container
        // receives only downward scroll left over after the list reaches its top.
        PullToRefreshBox(isRefreshing=model.refreshing,onRefresh=model::refreshFromServer,state=pullState,
            modifier=Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state=listState,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=if(shown.isEmpty()) 0.dp else 12.dp)) {
                if(shown.isEmpty()) item {
                    Box(Modifier.fillParentMaxSize().padding(30.dp),contentAlignment=Alignment.Center) {
                        Text(if(snapshot.articles.isEmpty()) "这里还没有文章\n添加 RSS 订阅，或等待下一轮采集上传。" else "当前筛选下没有文章",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else items(shown,key={it.id}) { article ->
                    Column(Modifier.animateItem()) {
                        SwipeArticleCard(model,article,groups[article.category].orEmpty(),onShortcut,allMode=mode=="all")
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.6f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun SwipeArticleCard(model:ReaderModel,article:Article,category:String,onShortcut:(Article,ArticleShortcut)->Unit,modifier:Modifier=Modifier,allMode:Boolean=false) {
    val latestArticle by rememberUpdatedState(article)
    val latestShortcut by rememberUpdatedState(onShortcut)
    val latestAllMode by rememberUpdatedState(allMode)
    val density=LocalDensity.current
    val minimumPx=with(density) { 40.dp.toPx() }
    val haptics=LocalHapticFeedback.current
    val rightMinimumPx=with(density) { 96.dp.toPx() }
    var widthPx by remember { mutableFloatStateOf(0f) }
    val latestWidth by rememberUpdatedState(widthPx)
    val gesture=remember(article.id) { ArticleSwipeGesture() }
    var offset by remember(article.id) { mutableFloatStateOf(0f) }
    var previewAction by remember(article.id) { mutableStateOf<ArticleShortcut?>(null) }
    var returnJob by remember(article.id) { mutableStateOf<Job?>(null) }
    val scope=rememberCoroutineScope()
    fun returnToRest() {
        returnJob?.cancel()
        returnJob=scope.launch { animate(offset,0f,animationSpec=tween(120)) { value,_ -> offset=value };previewAction=null }
    }
    val action=previewAction
    val ready=gesture.ready(widthPx,minimumPx,rightMinimumPx)
    Box(modifier.fillMaxWidth().onSizeChanged { widthPx=it.width.toFloat() }.clip(RectangleShape).pointerInput(article.id,density,haptics) {
        var feedbackSent=false
        detectHorizontalDragGestures(
            onDragStart={ returnJob?.cancel();feedbackSent=false;gesture.begin(latestArticle,latestAllMode,offset);previewAction=gesture.preview() },
            onHorizontalDrag={ change,delta ->
                change.consume()
                offset=gesture.drag(delta,latestWidth)
                previewAction=gesture.preview()
                // Signal the release threshold once, without repeated vibration while dragging.
                if(!feedbackSent&&gesture.ready(latestWidth,minimumPx,rightMinimumPx)) {
                    feedbackSent=true
                    haptics.performHapticFeedback(
                        if(Build.VERSION.SDK_INT>=34) HapticFeedbackType.GestureThresholdActivate
                        else HapticFeedbackType.TextHandleMove
                    )
                }
            },
            onDragEnd={
                val commit=gesture.release(latestWidth,minimumPx,rightMinimumPx)
                if(commit!=null) latestShortcut(commit.article,commit.action)
                returnToRest()
            },
            onDragCancel={ gesture.cancel();returnToRest() }
        )
    }) {
        val background=if(offset==0f||action==null) Color.Transparent else
            if(action==ArticleShortcut.Favorite) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer
        Box(Modifier.matchParentSize().background(background),
            contentAlignment=if(offset>0f) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight) {
            if(offset!=0f&&action!=null) Column(Modifier.width(if(offset<0f) 40.dp else 64.dp).fillMaxHeight(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                val ink=if(action==ArticleShortcut.Favorite) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
                Text(when(action) { ArticleShortcut.Favorite->if(article.starred) "☆" else "★";ArticleShortcut.MarkUnread->"○";ArticleShortcut.MarkRead->"✓" },color=ink,style=MaterialTheme.typography.titleMedium)
                val already=action==ArticleShortcut.MarkUnread&&!article.read||action==ArticleShortcut.MarkRead&&article.read
                Text(when(action) { ArticleShortcut.Favorite->if(article.starred) "取消收藏" else "收藏";ArticleShortcut.MarkUnread->if(already) "已是未读" else "标未读";ArticleShortcut.MarkRead->if(already) "已是已读" else "标已读" },color=ink,style=MaterialTheme.typography.labelMedium,maxLines=2,textAlign=TextAlign.Center)
                Text(if(already) "无需修改" else if(ready) "松手" else "继续",color=ink,style=MaterialTheme.typography.labelSmall)
            }
        }
        Box(Modifier.absoluteOffset { IntOffset(offset.roundToInt(),0) }) {
            ArticleCard(model,article,category,onOpen={
                // A release belonging to a swipe must never reopen the article and mark it read again.
                if(offset==0f&&previewAction==null) model.open(latestArticle)
            })
        }
    }
}

@Composable fun ArticleCard(model:ReaderModel,article:Article,category:String,onOpen:()->Unit={model.open(article)}) {
    Card(onClick=onOpen,shape=RectangleShape,colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val image=article.imageKeys.firstOrNull()
            val coverWidth=(maxWidth*.33f).coerceIn(96.dp,124.dp)
            Row(Modifier.fillMaxWidth().heightIn(min=88.dp).padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                if(image!=null) RemoteImage(model.repo,image,Modifier.width(coverWidth).aspectRatio(16f/9f))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text(article.title,style=MaterialTheme.typography.bodyLarge,fontWeight=if(article.read) FontWeight.Medium else FontWeight.SemiBold,
                            color=if(article.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                        if(article.starred) Text("★",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
                        if(!article.read) Box(Modifier.size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    }
                    if(image==null) {
                        val preview=article.data.optString("body_text").replace(Regex("\\s+")," ").take(100)
                        if(preview.isNotBlank()&&preview!=article.title) Text(preview,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    Text(article.author.ifBlank { article.source },style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(listOf(if(article.read) "已读" else "未读",category,displayTime(article),if(article.data.has("archived_at")) "云存档" else "").filter(String::isNotBlank).joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}
@Composable fun RemoteImage(repo:Repository,key:String,modifier:Modifier,avatar:Boolean=false) {
    val snapshot by repo.state.collectAsState()
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null,key,snapshot.lastSync) {
        value=withContext(Dispatchers.IO) { runCatching {
            val bytes=repo.image(key)
            val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true };BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            val opts=BitmapFactory.Options().apply { var sample=1;while(bounds.outWidth/sample>1400||bounds.outHeight/sample>1400) sample*=2;inSampleSize=sample }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)?.asImageBitmap()
        }.getOrNull() }
    }
    val image=bitmap
    if(image!=null) Image(image,if(avatar) "作者头像" else "文章配图",modifier,contentScale=ContentScale.Crop)
    else Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center) { Text(if(avatar) "·" else "图片待缓存",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable fun Subscriptions(model:ReaderModel,snapshot:Snapshot) {
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var add by remember { mutableStateOf(false) }
    var newGroup by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    val context=LocalContext.current
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) model.run { val bytes=context.contentResolver.openInputStream(uri)!!.use { readBounded(it,1024*1024) };model.repo.importOpml(bytes);model.repo.sync() }
    }
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        if(uri!=null) model.run { context.contentResolver.openOutputStream(uri)!!.use { it.write(model.repo.exportOpml()) };withContext(Dispatchers.Main) { model.notice="订阅列表已导出" } }
    }
    LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Button(onClick={add=true}) { Text("＋ 添加订阅") }
                OutlinedButton(onClick={newGroup=true}) { Text("新建分组") }
            }
        }
        item { Text("订阅地址和分组会同步到服务器，新设备登录后自动恢复。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
        items(snapshot.subscriptions,key={it.getString("id")}) { sub ->
            val data=sub.getJSONObject("data")
            Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(data.optString("title").ifBlank { "未命名订阅" },style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                        Switch(checked=data.optBoolean("enabled",true),onCheckedChange={model.edit("subscription",sub.getString("id"),JSONObject().put("enabled",it))})
                    }
                    Text(data.getString("url"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Row { TextButton(onClick={editing=sub}) { Text("编辑") };TextButton(onClick={deleting=sub}) { Text("删除") } }
                }
            }
        }
        item { HorizontalDivider();Text("分组",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(vertical=12.dp)) }
        items(snapshot.groups,key={it.getString("id")}) { group ->
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(group.getJSONObject("data").getString("title"),modifier=Modifier.weight(1f))
                if(group.getString("id") !in categories) TextButton(onClick={model.edit("group",group.getString("id"),JSONObject(),true)}) { Text("删除") }
            }
        }
        item {
            Row { TextButton(onClick={importer.launch(arrayOf("*/*"))}) { Text("导入 OPML") };TextButton(onClick={exporter.launch("grass-subscriptions.opml")}) { Text("导出 OPML") } }
        }
    }
    if(add||editing!=null) SubscriptionDialog(snapshot,editing,onDismiss={add=false;editing=null}) { id,data ->
        model.edit("subscription",id,data);add=false;editing=null
    }
    if(newGroup) AlertDialog(onDismissRequest={newGroup=false},title={Text("新建分组")},text={OutlinedTextField(groupName,{groupName=it},label={Text("分组名称")},singleLine=true)},
        confirmButton={TextButton(enabled=groupName.isNotBlank(),onClick={model.edit("group",UUID.randomUUID().toString(),JSONObject().put("title",groupName.trim()).put("order",snapshot.groups.size));newGroup=false;groupName=""}){Text("保存")}},dismissButton={TextButton(onClick={newGroup=false}){Text("取消")}})
    deleting?.let { sub -> AlertDialog(onDismissRequest={deleting=null},title={Text("删除订阅？")},text={Text("此删除会同步到你的其他设备。")},
        confirmButton={TextButton(onClick={model.edit("subscription",sub.getString("id"),JSONObject(),true);deleting=null}){Text("删除")}},dismissButton={TextButton(onClick={deleting=null}){Text("取消")}}) }
}

@Composable fun SubscriptionDialog(snapshot:Snapshot,editing:JSONObject?,onDismiss:()->Unit,onSave:(String,JSONObject)->Unit) {
    val data=editing?.getJSONObject("data")
    var url by remember { mutableStateOf(data?.optString("url").orEmpty()) }
    var title by remember { mutableStateOf(data?.optString("title").orEmpty()) }
    var group by remember { mutableStateOf(data?.optJSONArray("group_ids")?.optString(0).orEmpty()) }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest=onDismiss,title={Text(if(editing==null) "添加 RSS / Atom" else "编辑订阅")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(title,{title=it},label={Text("名称")},singleLine=true)
            OutlinedTextField(url,{url=it},label={Text("HTTPS 订阅地址")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri))
            Text("放入分组",style=MaterialTheme.typography.labelMedium)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                item { FilterChip(selected=group.isBlank(),onClick={group=""},label={Text("未分组")}) }
                items(snapshot.groups) { g -> val id=g.getString("id");FilterChip(selected=group==id,onClick={group=id},label={Text(g.getJSONObject("data").getString("title"))}) }
            }
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
        }
    },confirmButton={TextButton(onClick={
        val clean=runCatching { url.trim().toHttpUrl() }.getOrNull()
        when {
            clean==null||!clean.isHttps||clean.username.isNotBlank()||clean.password.isNotBlank()->error="请填写有效的 HTTPS 订阅地址"
            snapshot.subscriptions.any { it.getString("id")!=editing?.getString("id")&&it.getJSONObject("data").getString("url")==clean.toString() }->error="此地址已经订阅"
            else->onSave(editing?.getString("id") ?: UUID.randomUUID().toString(),JSONObject().put("url",clean.toString()).put("title",title.trim().ifBlank { clean.host })
                .put("group_ids",if(data?.optJSONArray("group_ids")?.optString(0).orEmpty()==group&&data!=null) data.optJSONArray("group_ids") ?: JSONArray() else JSONArray().apply { if(group.isNotBlank()) put(group) })
                .apply { if(editing==null) { put("enabled",true);put("order",snapshot.subscriptions.size) } })
        }
    }) { Text("保存") }},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable fun Settings(model:ReaderModel,snapshot:Snapshot,onLogin:()->Unit) {
    var logout by remember { mutableStateOf(false) }
    LazyColumn(contentPadding=PaddingValues(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        item { Text("服务器",style=MaterialTheme.typography.titleLarge);Text(snapshot.session?.base.orEmpty(),modifier=Modifier.padding(top=8.dp));Text(snapshot.session?.user.orEmpty(),color=MaterialTheme.colorScheme.onSurfaceVariant) }
        item { Text("最近同步  "+displayStamp(snapshot.lastSync));Text("待上传修改  ${snapshot.pending}");if(snapshot.message.isNotBlank()) Text(snapshot.message,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(top=8.dp)) }
        item { Text("收藏及已读／未读修改先保存在本机，下拉刷新或点击“同步”时一起上传。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
        item { Row { OutlinedButton(onClick=onLogin){Text("重新连接")};Spacer(Modifier.width(10.dp));TextButton(onClick={logout=true}){Text("退出登录")} } }
        item { HorizontalDivider();Text("阅读外观",style=MaterialTheme.typography.titleLarge,modifier=Modifier.padding(top=18.dp)) }
        item {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("原文返回悬浮球")
                    Text("跳转到其他 App 或浏览器后，一键返回刚才的文章。首次使用需允许悬浮窗权限。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked=model.returnBubble,onCheckedChange=model::returnBubble)
            }
        }
        item {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("system" to "跟随系统","light" to "浅色","dark" to "深色").forEach { (key,label)->FilterChip(selected=model.theme==key,onClick={model.displayTheme(key)},label={Text(label)}) }
            }
            Text("浅色主题",style=MaterialTheme.typography.labelLarge,modifier=Modifier.padding(top=8.dp))
            LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                items(lightThemes,key={it.key}) { option ->
                    FilterChip(selected=model.palette==option.key&&model.theme!="dark",onClick={model.palette(option.key)},
                        leadingIcon={Box(Modifier.size(16.dp).clip(CircleShape).background(themeColor(option.primary)))},label={Text(option.title)})
                }
            }
            Text("正文字号 ${model.fontSize.toInt()}")
            Slider(value=model.fontSize,onValueChange=model::size,valueRange=15f..26f,steps=10)
        }
        item {
            OutlinedButton(enabled=!model.busy,onClick={model.run { val failed=model.repo.cache(snapshot.articles.take(50));withContext(Dispatchers.Main){model.notice=if(failed==0) "最近 50 篇文章的配图已缓存" else "缓存完成，$failed 张图片未能读取"} }}) { Text("缓存最近文章的配图") }
            Text("正文在同步时保存在本机。图片缓存上限 256 MB，超出后优先清理较旧图片。后台约每小时尝试同步，执行时间受系统省电影响。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { HorizontalDivider();Text("采集状态",style=MaterialTheme.typography.titleLarge,modifier=Modifier.padding(top=18.dp)) }
        if(snapshot.statuses.isEmpty()) item { Text("服务器还没有采集记录",color=MaterialTheme.colorScheme.onSurfaceVariant) }
        items(snapshot.statuses) { doc ->
            val d=doc.getJSONObject("data")
            Column {
                Text(doc.getString("id")+" · "+when(d.optString("status")){"ok"->"完成";"partial"->"部分完成";"login_required"->"需要登录";"failed"->"失败";else->"跳过"},fontWeight=FontWeight.SemiBold)
                Text(displayStamp(d.optString("checked_at")),style=MaterialTheme.typography.labelMedium)
                if(d.optString("message").isNotBlank()) Text(d.getString("message"),style=MaterialTheme.typography.bodySmall)
            }
        }
        item { Text("grass ${BuildConfig.VERSION_NAME}",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if(logout) AlertDialog(onDismissRequest={logout=false},title={Text("退出登录？")},text={Text("服务器上的订阅和文章会保留。尚未同步的修改会留在此账号的本地数据库中，再次登录后继续同步。")},confirmButton={TextButton(onClick={logout=false;model.run { model.repo.logout() }}){Text("退出")}},dismissButton={TextButton(onClick={logout=false}){Text("取消")}})
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ReaderScreen(model:ReaderModel,article:Article,dark:Boolean) {
    val returnProgress=model.returnedReaderPosition?.takeIf { it.articleId==article.id }?.progress
    var progress by rememberSaveable(article.id) { mutableFloatStateOf(returnProgress ?: article.progress) }
    var refreshGeneration by remember(article.id) { mutableIntStateOf(0) }
    var refreshingImages by remember(article.id) { mutableStateOf(false) }
    val context=LocalContext.current
    val originalApp=remember(article.link) { originalAppLink(article.link) }
    var appUnavailable by remember(article.id) { mutableStateOf(false) }
    var askBubble by rememberSaveable(article.id) { mutableStateOf(false) }
    var pendingExternalUrl by rememberSaveable(article.id) { mutableStateOf<String?>(null) }
    var pendingExternalApp by rememberSaveable(article.id) { mutableStateOf(false) }
    fun launchExternal(url:String,native:Boolean,allowBubble:Boolean=true) {
        val session=model.repo.state.value.session
        val target=session?.let { readerReturnTarget(readerAccountKey(it.base,it.user),article.id,progress) }
        if(allowBubble&&model.returnBubble&&target!=null&&AndroidSettings.canDrawOverlays(context)) {
            if(!startReaderReturnBubble(context,target)) Toast.makeText(context,"悬浮球未能启动，可以从最近任务返回 grass",Toast.LENGTH_LONG).show()
        }
        val launched=if(native&&originalApp!=null) openOriginalApp(context,originalApp) else openLink(context,url)
        if(!launched) {
            stopReaderReturnBubble(context)
            if(native) appUnavailable=true else Toast.makeText(context,"暂时无法打开原文",Toast.LENGTH_SHORT).show()
        } else model.mark(article,JSONObject().put("progress",progress.coerceIn(0f,1f)))
    }
    val overlayPermission=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val url=pendingExternalUrl
        pendingExternalUrl=null
        if(url!=null) {
            val allowed=AndroidSettings.canDrawOverlays(context)
            if(!allowed) {
                model.returnBubble(false)
                Toast.makeText(context,"未开启悬浮窗，仍可从最近任务返回；可在设置中重新启用",Toast.LENGTH_LONG).show()
            }
            launchExternal(url,pendingExternalApp,allowed)
        }
    }
    fun openExternal(url:String,native:Boolean=false) {
        if(Uri.parse(url).scheme !in listOf("http","https")) return
        if(model.returnBubble&&!AndroidSettings.canDrawOverlays(context)) {
            pendingExternalUrl=url;pendingExternalApp=native;askBubble=true
        } else launchExternal(url,native)
    }
    fun close() = model.close(article,progress)
    BackHandler { close() }
    val reader=remember(article.id,dark,model.fontSize,model.palette) { readerHtml(article,dark,model.fontSize,model.palette) }
    Scaffold(topBar={TopAppBar(title={Text(article.source,maxLines=1,overflow=TextOverflow.Ellipsis)},navigationIcon={TextButton(onClick={close()}){Text("返回")}},actions={
        TextButton(onClick={model.mark(article,JSONObject().put("starred",!article.starred))}){Text(if(article.starred) "★" else "☆")}
        TextButton(onClick={refreshingImages=true;refreshGeneration++},enabled=!refreshingImages){Text(if(refreshingImages) "刷新中" else "刷新")}
        TextButton(onClick={model.selected=null;model.mark(article,JSONObject().put("read",false))}){Text("未读")}
    })},bottomBar={
        if(article.link.isNotBlank()) Surface(tonalElevation=3.dp) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=16.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                if(originalApp!=null) {
                    Button(onClick={openExternal(article.link,true)},modifier=Modifier.weight(1f)) {
                        Text("在${originalApp.label}打开",maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick={openExternal(article.link)}) { Text("网页原文") }
                } else Button(onClick={openExternal(article.link)},modifier=Modifier.fillMaxWidth()) { Text("查看原文") }
            }
        }
    }) { padding ->
        key(article.id,refreshGeneration) {
        AndroidView(modifier=Modifier.padding(padding).fillMaxSize(),factory={ ctx ->
            WebView(ctx).apply {
                val startingProgress=progress
                val refreshImages=refreshGeneration>0
                val requestGeneration=refreshGeneration
                var restoringPosition=true
                settings.cacheMode=android.webkit.WebSettings.LOAD_NO_CACHE
                settings.javaScriptEnabled=false
                settings.allowFileAccess=false;settings.allowContentAccess=false
                settings.domStorageEnabled=false;settings.mediaPlaybackRequiresUserGesture=true
                settings.builtInZoomControls=true;settings.displayZoomControls=false
                settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setBackgroundColor(android.graphics.Color.parseColor(if(dark) WarmDarkBackground else lightTheme(model.palette).background))
                webViewClient=object:WebViewClient() {
                    override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                        if(request.hasGesture()) openExternal(request.url.toString())
                        return true
                    }
                    override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse? {
                        val key=reader.second[request.url.toString()]
                        if(key==null) return WebResourceResponse("text/plain","utf-8",ByteArrayInputStream(byteArrayOf()))
                        return try {
                            val bytes=model.repo.image(key,refresh=refreshImages)
                            WebResourceResponse(imageMime(bytes),null,200,"OK",mapOf("Cache-Control" to "no-store"),ByteArrayInputStream(bytes))
                        }catch(_:Exception){WebResourceResponse("text/plain","utf-8",503,"Image unavailable",mapOf("Cache-Control" to "no-store"),ByteArrayInputStream(byteArrayOf()))}
                    }
                    override fun onPageFinished(view:WebView,url:String?) { view.postDelayed({if(refreshGeneration==requestGeneration){view.scrollTo(0,((view.contentHeight*view.scale-view.height).coerceAtLeast(0f)*startingProgress).toInt());restoringPosition=false;refreshingImages=false}},250) }
                }
                setOnScrollChangeListener { view,_,y,_,_ -> if(!restoringPosition) { val extent=(contentHeight*scale-view.height).coerceAtLeast(1f);progress=(y/extent).coerceIn(0f,1f) } }
                tag=reader.first
                loadDataWithBaseURL("https://myrss.local/",reader.first,"text/html","utf-8",null)
            }
        },update={web -> web.setBackgroundColor(android.graphics.Color.parseColor(if(dark) WarmDarkBackground else lightTheme(model.palette).background));if(web.tag!=reader.first) { web.tag=reader.first;web.loadDataWithBaseURL("https://myrss.local/",reader.first,"text/html","utf-8",null) } },onRelease={it.setOnScrollChangeListener(null);it.stopLoading();it.destroy()})
        }
    }
    if(appUnavailable) AlertDialog(onDismissRequest={appUnavailable=false},title={Text("暂时无法打开${originalApp?.label.orEmpty()}")},
        text={Text("可能尚未安装对应 App，或当前版本不支持这条链接。你可以继续查看网页原文。")},
        confirmButton={TextButton(onClick={appUnavailable=false;openExternal(article.link)}) { Text("打开网页原文") }},
        dismissButton={TextButton(onClick={appUnavailable=false}) { Text("取消") }})
    if(askBubble) AlertDialog(onDismissRequest={askBubble=false;pendingExternalUrl=null},title={Text("启用返回阅读悬浮球？")},
        text={Text("允许 grass“显示在其他应用上层”后，打开原文时会出现一个可拖动的 grass 小图标。点击返回当前文章和阅读位置，回到 grass 后自动收起。")},
        confirmButton={TextButton(onClick={
            askBubble=false
            try { overlayPermission.launch(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:${context.packageName}"))) }
            catch(_:Exception) {
                val url=pendingExternalUrl;pendingExternalUrl=null;model.returnBubble(false)
                Toast.makeText(context,"此设备未提供悬浮窗设置入口",Toast.LENGTH_SHORT).show()
                if(url!=null) launchExternal(url,pendingExternalApp,false)
            }
        }) { Text("去授权") }},
        dismissButton={TextButton(onClick={
            askBubble=false;model.returnBubble(false)
            val url=pendingExternalUrl;pendingExternalUrl=null
            if(url!=null) launchExternal(url,pendingExternalApp,false)
        }) { Text("直接打开原文") }})
}
fun readerHtml(article:Article,dark:Boolean,font:Float,palette:String="warm"):Pair<String,Map<String,String>> {
    val assets=linkedMapOf<String,String>()
    fun local(key:String):String { val path="https://myrss.local/image/"+sha256(key);assets[path]=key;return path }
    var body=imagePattern.replace(article.html) { match ->
        val key=match.groupValues.drop(1).firstOrNull(String::isNotBlank).orEmpty().replace("&amp;","&")
        if(key.startsWith("media:")&&key.removePrefix("media:").matches(Regex("[a-f0-9]{64}"))||key.startsWith("https://")) "<img loading=\"lazy\" src=\"${local(key)}\">" else "<p>[图片暂不可用]</p>"
    }
    for(key in article.imageKeys) if(key !in assets.values) body+="<p><img loading=\"lazy\" src=\"${local(key)}\"></p>"
    val author=if(article.avatar.isNotBlank()) "<img class=\"avatar\" src=\"${local(article.avatar)}\">" else ""
    val reason=article.data.optString("recommendation_reason").takeIf(String::isNotBlank)?.let { "<aside>推荐理由<br>${escape(it)}</aside>" }.orEmpty()
    val failures=article.data.optJSONArray("source_media_failures")?.length() ?: 0
    val warn=if(failures>0) "<aside>原来源有 $failures 张图片未采集成功，等待补采。</aside>" else ""
    val context=article.data.optJSONObject("context")
    val contextText=listOf(context?.optString("thread_title"),context?.optString("floor")?.takeIf { it.isNotBlank() }?.let { "第 $it 楼" },context?.optString("reply_to")).filterNotNull().filter(String::isNotBlank).joinToString(" · ")
    val colors=lightTheme(palette)
    val color=if(dark) "#F1DFD1" else colors.text;val background=if(dark) WarmDarkBackground else colors.background
    val linkColor=if(dark) "#F3B18B" else colors.primary
    val html="""<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https://myrss.local; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-src 'none'; media-src 'none'"><style>body{margin:0;padding:22px;color:$color;background:$background;font:normal ${font.toInt()}px/1.85 sans-serif;overflow-wrap:anywhere}article{max-width:760px;margin:auto}h1{font-size:1.5em;line-height:1.4;margin:16px 0}p{margin:0 0 1em}img{max-width:100%;height:auto;display:block;margin:12px auto}a{color:$linkColor}pre{white-space:pre-wrap}blockquote,aside{border-left:3px solid $linkColor;padding:8px 14px;margin:18px 0;opacity:.85}small{opacity:.65;font-size:.75em}.avatar{display:inline-block;width:30px;height:30px;border-radius:50%;vertical-align:middle;margin:0 8px 0 0}table{max-width:100%;font-size:.8em}iframe,video,audio,form,script{display:none}</style></head><body><article>$author<small>${escape(article.author.ifBlank { article.source })}</small><h1>${escape(article.title)}</h1><small>${escape(displayTime(article))} · ${escape(article.source)}</small>${if(contextText.isBlank()) "" else "<aside>${escape(contextText)}</aside>"}<hr>$body$reason$warn</article></body></html>"""
    return html to assets
}
fun imageMime(bytes:ByteArray)=when {
    bytes.size>3&&bytes[0]==0x89.toByte()&&bytes[1]==0x50.toByte()->"image/png"
    bytes.size>3&&bytes[0]==0xff.toByte()&&bytes[1]==0xd8.toByte()->"image/jpeg"
    bytes.size>6&&String(bytes.copyOfRange(0,3))=="GIF"->"image/gif"
    bytes.size>12&&String(bytes.copyOfRange(0,4))=="RIFF"->"image/webp"
    else->"image/avif"
}
fun openLink(context:Context,url:String):Boolean {
    val uri=Uri.parse(url)
    if(uri.scheme !in listOf("http","https")) return false
    return runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,uri));true }.getOrDefault(false)
}
fun displayStamp(value:String):String = runCatching { OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) }.getOrDefault("尚未同步")
fun displayTime(article:Article):String {
    if(article.time.isBlank()||article.datePrecision=="unknown") return "发布时间未核实"
    return runCatching {
        val date=OffsetDateTime.parse(article.time).atZoneSameInstant(ZoneId.systemDefault())
        date.format(DateTimeFormatter.ofPattern(if(article.datePrecision=="day") "yyyy-MM-dd" else "MM-dd HH:mm"))
    }.getOrDefault("发布时间未核实")
}
