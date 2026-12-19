package app.myrss

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.text.Html
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

const val DEFAULT_BASE = "https://8.153.160.1:9092/feeds/"
val categories = linkedMapOf("finance" to "理财", "diary" to "电波", "art" to "艺术", "interests" to "技术与兴趣", "recommendations" to "推荐")
fun JSONObject.copy() = JSONObject(toString())
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun merged(base: JSONObject, patch: JSONObject): JSONObject = base.copy().apply { patch.keys().forEach { put(it, patch.get(it)) } }

data class Session(val base: String, val user: String, val token: String)
class Vault(context: Context) {
    private val prefs = context.getSharedPreferences("connection", Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("myrss.session", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("myrss.session", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun get(): Session? = runCatching {
        val raw = prefs.getString("session", null) ?: return null
        val bytes = Base64.decode(raw, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12))) }
        val data = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        Session(data.getString("base"), data.getString("user"), data.getString("token"))
    }.getOrNull()
    fun put(session: Session) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val json = JSONObject().put("base", session.base).put("user", session.user).put("token", session.token)
        val raw = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        check(prefs.edit().putString("session", Base64.encodeToString(raw, Base64.NO_WRAP)).commit())
    }
    fun clear() { prefs.edit().clear().commit() }
}

class ApiError(val status: Int, val code: String) : IOException(when (status) {
    401 -> "登录已过期或凭据错误，请重新登录"
    403 -> "账号没有此操作的权限"
    429 -> "服务器请求较多，请稍后同步"
    503 -> "服务器暂时忙，请稍后同步"
    else -> "服务器返回 $status（$code）"
})

class Network(context: Context) {
    private val normal = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val dedicated: OkHttpClient
    init {
        val certificate = context.resources.openRawResource(R.raw.server_ca).use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("myrss", certificate) }
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }.trustManagers.single() as X509TrustManager
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
        dedicated = normal.newBuilder().sslSocketFactory(tls.socketFactory, manager).build()
    }
    fun base(raw: String): String {
        val url = raw.trim().trimEnd('/').plus('/').toHttpUrl()
        require(url.isHttps && url.username.isBlank() && url.password.isBlank() && url.query == null && url.fragment == null) { "服务器地址需要有效的 HTTPS 路径" }
        return url.toString()
    }
    private fun client(base: String) = base.toHttpUrl().let { if (it.host == "8.153.160.1" && it.port == 9092) dedicated else normal }
    fun api(session: Session, path: String, value: JSONObject? = null, authenticated: Boolean = true): JSONObject {
        require(path.startsWith("api/") && !path.contains(".."))
        val request = Request.Builder().url(session.base + path).header("Accept", "application/json")
        if (authenticated) request.header("Authorization", "Bearer " + session.token)
        if (value != null) request.post(value.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        client(session.base).newCall(request.build()).execute().use { response ->
            val bytes = response.body?.byteStream()?.use { readBounded(it, 3 * 1024 * 1024) } ?: byteArrayOf()
            val result = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrDefault(JSONObject())
            if (!response.isSuccessful) throw ApiError(response.code, result.optString("error", "http_error"))
            check(result.length() > 0) { "服务器没有返回有效的 JSON" }
            return result
        }
    }
    fun media(session: Session, hash: String): ByteArray {
        require(hash.matches(Regex("[a-f0-9]{64}")))
        val request = Request.Builder().url(session.base + "media/" + hash).header("Authorization", "Bearer " + session.token).build()
        client(session.base).newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ApiError(response.code, "image_unavailable")
            val data = response.body!!.byteStream().use { readBounded(it, 16 * 1024 * 1024) }
            check(sha256(data) == hash) { "图片完整性校验失败" }
            return data
        }
    }
    fun uploadMedia(session: Session, hash: String, bytes: ByteArray) {
        require(hash.matches(Regex("[a-f0-9]{64}"))&&bytes.size<=16*1024*1024)
        val request=Request.Builder().url(session.base+"api/media/"+hash)
            .header("Authorization","Bearer "+session.token)
            .put(bytes.toRequestBody("application/octet-stream".toMediaType())).build()
        client(session.base).newCall(request).execute().use { response ->
            if(!response.isSuccessful) throw ApiError(response.code,"favorite_image_upload_failed")
        }
    }
    fun fetch(raw: String, limit: Int = 4 * 1024 * 1024): Pair<ByteArray, String> {
        var url = raw.toHttpUrl()
        repeat(6) {
            require(url.isHttps && url.username.isBlank() && url.password.isBlank()) { "此版本仅连接 HTTPS 订阅与图片地址" }
            val request = Request.Builder().url(url).header("User-Agent", "grass/0.1 Android").build()
            normal.newCall(request).execute().use { response ->
                if (response.code in listOf(301, 302, 303, 307, 308)) {
                    url = url.resolve(response.header("Location").orEmpty()) ?: throw IOException("重定向地址无效")
                } else {
                    if (!response.isSuccessful) throw ApiError(response.code, "feed_unavailable")
                    return response.body!!.byteStream().use { readBounded(it, limit) } to url.toString()
                }
            }
        }
        throw IOException("重定向次数过多")
    }
}
fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val size = input.read(buffer)
        if (size < 0) return out.toByteArray()
        require(out.size() + size <= limit) { "内容超过允许的大小" }
        out.write(buffer, 0, size)
    }
}

class LocalStore(context: Context, account: String) : SQLiteOpenHelper(context, "myrss-${sha256(account).take(24)}.db", null, 1) {
    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE docs(kind TEXT,id TEXT,rev INTEGER,deleted INTEGER,json TEXT,PRIMARY KEY(kind,id))")
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY,value TEXT)")
        db.execSQL("CREATE TABLE pending(seq INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT,id TEXT,patch TEXT,deleted INTEGER,request TEXT)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    fun transaction(block: (SQLiteDatabase) -> Unit) {
        writableDatabase.beginTransaction()
        try { block(writableDatabase); writableDatabase.setTransactionSuccessful() } finally { writableDatabase.endTransaction() }
    }
    fun put(db: SQLiteDatabase, doc: JSONObject) {
        val old = document(doc.getString("kind"), doc.getString("id"))
        if (old != null && old.optLong("rev") > doc.optLong("rev")) return
        db.insertWithOnConflict("docs", null, ContentValues().apply {
            put("kind", doc.getString("kind")); put("id", doc.getString("id")); put("rev", doc.optLong("rev"))
            put("deleted", if (doc.optBoolean("deleted")) 1 else 0); put("json", doc.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun document(kind: String, id: String): JSONObject? = readableDatabase.rawQuery("SELECT json FROM docs WHERE kind=? AND id=?", arrayOf(kind, id)).use { c -> if (c.moveToFirst()) JSONObject(c.getString(0)) else null }
    fun documents(kind: String): List<JSONObject> = readableDatabase.rawQuery("SELECT json FROM docs WHERE kind=?", arrayOf(kind)).use { c -> buildList { while(c.moveToNext()) add(JSONObject(c.getString(0))) } }
    fun meta(key: String, default: String = "0"): String = readableDatabase.rawQuery("SELECT value FROM meta WHERE key=?", arrayOf(key)).use { if(it.moveToFirst()) it.getString(0) else default }
    fun setMeta(db: SQLiteDatabase, key: String, value: String) { db.insertWithOnConflict("meta", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE) }
    fun pending(): List<JSONObject> = readableDatabase.rawQuery("SELECT seq,kind,id,patch,deleted,request FROM pending ORDER BY seq", null).use { c -> buildList { while(c.moveToNext()) add(JSONObject().put("seq",c.getLong(0)).put("kind",c.getString(1)).put("id",c.getString(2)).put("patch",JSONObject(c.getString(3))).put("deleted",c.getInt(4)==1).put("request",c.getString(5))) } }
    fun queue(kind: String, id: String, patch: JSONObject, deleted: Boolean = false) {
        writableDatabase.insertOrThrow("pending", null, ContentValues().apply { put("kind",kind);put("id",id);put("patch",patch.toString());put("deleted",if(deleted) 1 else 0);put("request","") })
    }
    fun view(kind: String): List<JSONObject> {
        val docs = documents(kind).associateBy { it.getString("id") }.toMutableMap()
        for (op in pending().filter { it.getString("kind") == kind }) {
            val id = op.getString("id")
            val old = docs[id]
            if (old?.optBoolean("deleted") == true && !op.optBoolean("deleted")) continue
            docs[id] = JSONObject().put("id",id).put("kind",kind).put("rev",old?.optLong("rev") ?: 0)
                .put("deleted",op.optBoolean("deleted")).put("data",merged(old?.optJSONObject("data") ?: JSONObject(),op.getJSONObject("patch")))
        }
        return docs.values.filterNot { it.optBoolean("deleted") }
    }
}

data class Article(val id: String, val data: JSONObject, val local: Boolean, val read: Boolean, val starred: Boolean, val progress: Float) {
    val title get() = data.optString("title")
    val category get() = data.optString("category")
    val source get() = data.optString("source_title", data.optString("platform"))
    val author get() = data.optJSONObject("author")?.optString("name").orEmpty()
    val link get() = data.optString("original_url")
    val time get() = data.optString("published_at")
    val datePrecision get() = data.optString("published_precision", "unknown")
    val html get() = data.optString("body_html").ifBlank { "<p>" + escape(data.optString("body_text")).replace("\n", "<br>") + "</p>" }
    val imageKeys: List<String> get() = if(local) data.optJSONArray("external_images")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
        else data.optJSONArray("images")?.objects()?.map { "media:" + it.getString("sha256") }.orEmpty()
    val avatar: String get() = data.optJSONObject("author")?.optString("avatar_sha256")?.takeIf(String::isNotBlank)?.let { "media:$it" }.orEmpty()
}
data class Snapshot(val session: Session? = null, val articles: List<Article> = emptyList(), val subscriptions: List<JSONObject> = emptyList(),
                    val groups: List<JSONObject> = emptyList(), val statuses: List<JSONObject> = emptyList(), val pending: Int = 0,
                    val syncing: Boolean = false, val message: String = "", val lastSync: String = "")

class Repository(private val context: Context) {
    private val vault = Vault(context)
    val network = Network(context)
    val state = MutableStateFlow(Snapshot(session = vault.get()))
    private val locks=RepositoryLocks()
    val mutex = locks.network
    @Volatile private var session = vault.get()
    private var store = LocalStore(context, session?.let { it.base + "\n" + it.user } ?: "disconnected")

    fun refresh(message: String = state.value.message) = locks.local {
        val states = store.view("read_state").associate { it.getString("id") to it.getJSONObject("data") }
        val subs = store.view("subscription").sortedBy { it.getJSONObject("data").optInt("order") }
        val subIds = subs.map { it.getString("id") }.toSet()
        val docs = store.view("article").map { it to false } + store.view("local_article").filter {
            it.getJSONObject("data").optString("subscription_id") in subIds || states[it.getString("id")]?.optBoolean("starred")==true
        }.map { it to true }
        fun article(doc:JSONObject,local:Boolean):Article {
            val id = doc.getString("id"); val read = states[id] ?: JSONObject()
            return Article(id, doc.getJSONObject("data"), local, read.optBoolean("read"), read.optBoolean("starred"), read.optDouble("progress",0.0).toFloat())
        }
        val articles = restoredArticles(docs.map { (doc,local)->article(doc,local) },store.view("favorite_article").map { article(it,false) })
        state.update { it.copy(session=session, articles=articles, subscriptions=subs, groups=store.view("group").sortedBy { it.getJSONObject("data").optInt("order") },
            statuses=store.view("collection_status"), pending=store.pending().size,message=message,lastSync=store.meta("last_sync", "")) }
    }
    suspend fun login(base: String, user: String, password: String) = mutex.withLock {
        val target = Session(network.base(base), user.trim(), "")
        val info = network.api(target,"api/info",authenticated=false)
        require(info.optInt("api_version") == 1) { "此服务器的接口版本暂不支持" }
        val reply = network.api(target,"api/login",JSONObject().put("username",target.user).put("password",password),false)
        val next = target.copy(token=reply.getString("token"))
        locks.local {
            vault.put(next); session=next
            store.close();store=LocalStore(context,next.base+"\n"+next.user)
            refresh("连接成功，正在恢复订阅")
        }
    }
    suspend fun logout() = mutex.withLock {
        val current = session
        val revoked = current == null || runCatching { network.api(current,"api/logout",JSONObject()) }.isSuccess
        locks.local { vault.clear();session=null;store.close();store=LocalStore(context,"disconnected");refresh("") }
        if(!revoked) state.update { it.copy(message="已在本机退出；网络不可用，服务器会话将按有效期过期") }
    }
    suspend fun edit(kind: String, id: String, patch: JSONObject, deleted: Boolean = false) = mutex.withLock {
        check(session != null) { "请先连接服务器" }
        store.queue(kind,id,patch,deleted);refresh("已保存到本机，等待同步")
    }
    suspend fun readState(article: Article, patch: JSONObject) = locks.local {
        check(session!=null) { "请先连接服务器" }
        store.transaction {
            store.queue("read_state",article.id,patch.copy().put("article_id",article.id).apply { if(article.link.isNotBlank()) put("article_url",article.link) })
            if(patch.optBoolean("starred")&&store.document("favorite_article",article.id)==null&&
                store.pending().none { it.getString("kind")=="favorite_article"&&it.getString("id")==article.id }) {
                store.queue("favorite_article",article.id,favoriteArchiveDraft(article))
            }
        }
        refresh("已保存到本机，等待同步")
    }

    private fun queueMissingFavorites() = locks.local {
        val pending=store.pending().filter { it.getString("kind")=="favorite_article" }.map { it.getString("id") }.toSet()
        for(article in state.value.articles.filter { it.starred }) {
            if(store.document("favorite_article",article.id)==null&&article.id !in pending)
                store.queue("favorite_article",article.id,favoriteArchiveDraft(article))
        }
    }

    private fun prepareFavorite(current:Session,draft:JSONObject):JSONObject {
        val data=draft.copy()
        val mapping=linkedMapOf<String,String>()
        val keys=linkedSetOf<String>()
        data.optJSONArray("external_images")?.let { a -> for(i in 0 until a.length()) keys.add(a.getString(i)) }
        imagePattern.findAll(data.optString("body_html")).forEach { match ->
            keys.add(match.groupValues.drop(1).firstOrNull(String::isNotBlank).orEmpty().replace("&amp;","&"))
        }
        val failures=data.optJSONArray("source_media_failures") ?: JSONArray()
        for(key in keys.filter { it.startsWith("https://") }) {
            val bytes=try { image(key) } catch(e:CancellationException) { throw e } catch(e:Exception) {
                failures.put(JSONObject().put("original_url",key).put("reason",safeError(e)));continue
            }
            val hash=sha256(bytes)
            try { network.uploadMedia(current,hash,bytes) }
            catch(e:ApiError) {
                if(e.status !in listOf(415,507)) throw e
                failures.put(JSONObject().put("original_url",key).put("reason",safeError(e)));continue
            }
            mapping[key]=hash
        }
        val images=data.optJSONArray("images")?.objects().orEmpty().associateBy { it.getString("sha256") }.toMutableMap()
        for(hash in mapping.values) images.putIfAbsent(hash,JSONObject().put("sha256",hash).put("alt",""))
        data.put("images",JSONArray(images.values.toList()))
        data.put("body_html",archivedFavoriteBody(data.optString("body_html"),mapping))
        data.put("source_media_failures",failures)
        data.remove("external_images")
        return data
    }

    private fun push(current: Session,includeReadingState:Boolean): Int {
        var attempts = 0
        var discarded = 0
        while(true) {
            val queued=store.pending()
            // Favorite image archiving must not delay newer read/favorite flag changes.
            val pending = nextPendingSync(queued,includeReadingState) ?: return discarded
            check(++attempts <= 2000) { "待同步修改较多，请再次同步" }
            val kind = pending.getString("kind");val id=pending.getString("id");val seq=pending.getLong("seq")
            val old = store.document(kind,id)
            if(old?.optBoolean("deleted") == true && !pending.optBoolean("deleted")) {
                store.writableDatabase.delete("pending","seq=?",arrayOf(seq.toString()))
                discarded++
                continue
            }
            var request = pending.getString("request")
            if(request.isBlank()) {
                val op = JSONObject().put("op_id",UUID.randomUUID().toString()).put("kind",kind).put("id",id)
                    .put("base_rev",old?.optLong("rev") ?: 0).put("deleted",pending.getBoolean("deleted"))
                if(!pending.getBoolean("deleted")) {
                    var data=merged(old?.optJSONObject("data") ?: JSONObject(),pending.getJSONObject("patch"))
                    if(kind=="favorite_article") data=prepareFavorite(current,data)
                    op.put("data",data)
                }
                request=op.toString()
                store.writableDatabase.update("pending",ContentValues().apply { put("request",request) },"seq=?",arrayOf(seq.toString()))
            }
            val result=network.api(current,"api/sync",JSONObject().put("operations",JSONArray().put(JSONObject(request)))).getJSONArray("results").getJSONObject(0)
            locks.local { store.transaction { db ->
                when(result.getString("status")) {
                    "applied" -> { store.put(db,result.getJSONObject("document"));db.delete("pending","seq=?",arrayOf(seq.toString())) }
                    "conflict" -> {
                        val remote=result.optJSONObject("current")
                        if(remote==null) db.delete("docs","kind=? AND id=?",arrayOf(kind,id)) else store.put(db,remote)
                        db.update("pending",ContentValues().apply { put("request","") },"seq=?",arrayOf(seq.toString()))
                    }
                    else -> throw IOException("服务器拒绝此修改："+result.getString("status"))
                }
            } }
        }
    }
    private fun pull(current: Session) {
        var cursor=store.meta("cursor").toLong();var until: Long?=null
        do {
            val page=network.api(current,"api/sync?cursor=$cursor&limit=100"+(until?.let { "&until=$it" } ?: ""))
            until=page.getLong("until");val next=page.getLong("next_cursor")
            check(next >= cursor) { "同步游标异常" }
            locks.local { store.transaction { db -> page.getJSONArray("changes").objects().forEach { store.put(db,it) };store.setMeta(db,"cursor",next.toString()) } }
            val more=page.getBoolean("has_more")
            check(!more || next>cursor) { "同步没有进展" }
            cursor=next
        } while(more)
    }
    suspend fun sync(fetchFeeds: Boolean = true,includeReadingState:Boolean=false) = mutex.withLock {
        val current=session ?: return@withLock
        state.update { it.copy(syncing=true,message="正在同步…") }
        try {
            refresh();if(includeReadingState) queueMissingFavorites()
            val discarded=push(current,includeReadingState);pull(current);refresh()
            val errors=mutableListOf<String>()
            if(fetchFeeds) for(sub in store.view("subscription").filter { it.getJSONObject("data").optBoolean("enabled",true) }) {
                currentCoroutineContext().ensureActive()
                try { fetch(sub) } catch(e: CancellationException) { throw e } catch(e: Exception) { errors.add(sub.getJSONObject("data").optString("title")+"："+safeError(e)) }
            }
            store.setMeta(store.writableDatabase,"last_sync",Instant.now().toString())
            val conflict=if(discarded>0) "\n$discarded 项对象已在其他设备删除，已保留删除状态" else ""
            refresh((if(errors.isEmpty()) "同步完成" else "云同步完成，${errors.size} 个订阅读取失败\n"+errors.take(4).joinToString("\n"))+conflict)
        } catch(e: CancellationException) { throw e } catch(e: Exception) { refresh(safeError(e)) }
        finally { state.update { it.copy(syncing=false) } }
    }
    private fun fetch(sub: JSONObject) {
        val data=sub.getJSONObject("data");val url=data.getString("url")
        val (bytes, finalUrl)=network.fetch(url)
        val feed=FeedParser.parse(bytes,finalUrl)
        val collected=Instant.now().toString()
        locks.local { store.transaction { db ->
            feed.entries.forEach { entry ->
                val id=sha256(url+"\n"+entry.guid)
                val html=entry.html
                val article=JSONObject().put("title",entry.title).put("original_url",entry.link).put("platform","rss")
                    .put("source_title",data.optString("title").ifBlank { feed.title }).put("subscription_id",sub.getString("id"))
                    .put("category",data.optJSONArray("group_ids")?.optString(0).orEmpty()).put("author",JSONObject().put("name",entry.author))
                    .put("published_at",entry.published).put("published_precision",if(entry.published.isBlank()) "unknown" else "second")
                    .put("collected_at",store.document("local_article",id)?.getJSONObject("data")?.optString("collected_at") ?: collected)
                    .put("body_html",html).put("body_text",Html.fromHtml(html,Html.FROM_HTML_MODE_COMPACT).toString())
                    .put("external_images",JSONArray(entry.images))
                store.put(db,JSONObject().put("kind","local_article").put("id",id).put("rev",0).put("data",article))
            }
        } }
    }
    fun image(key: String, refresh: Boolean = false): ByteArray {
        val account=session ?: throw IOException("请先登录")
        val folder=File(context.filesDir,"media-"+sha256(account.base+"\n"+account.user).take(24)).apply { mkdirs() }
        val file=File(folder,sha256(key))
        if(!refresh && file.isFile) return file.readBytes()
        val bytes=if(key.startsWith("media:")) network.media(account,key.removePrefix("media:"))
            else network.fetch(key,16*1024*1024).first
        require(bytes.isNotEmpty())
        synchronized(this) {
            if(folder.exists()) {
                val temp=File.createTempFile("image-",".tmp",folder)
                try { temp.writeBytes(bytes);check(temp.renameTo(file)) } finally { temp.delete() }
                var used=folder.listFiles().orEmpty().sumOf { it.length() }
                for(old in folder.listFiles().orEmpty().sortedBy { it.lastModified() }) {
                    if(used <= 256L*1024*1024) break
                    if(old != file && old.delete()) used-=old.length()
                }
            }
        }
        return bytes
    }
    suspend fun cache(articles: List<Article>): Int {
        var failed=0
        for(article in articles) for(key in (article.imageKeys+listOf(article.avatar)).filter(String::isNotBlank).distinct()) {
            currentCoroutineContext().ensureActive()
            try { image(key) } catch(e:CancellationException) { throw e } catch(_:Exception) { failed++ }
        }
        return failed
    }
    suspend fun importOpml(bytes: ByteArray): Int = mutex.withLock {
        val imported=FeedParser.opml(bytes)
        require(imported.all { it.first.toHttpUrl().isHttps }) { "此版本仅支持 HTTPS 订阅，请先调整 OPML 中的 HTTP 地址" }
        val groups=store.view("group").associate { it.getJSONObject("data").getString("title") to it.getString("id") }.toMutableMap()
        val known=store.view("subscription").map { it.getJSONObject("data").getString("url") }.toMutableSet()
        var count=0
        store.transaction { _ ->
            for((url,title,group) in imported) {
                if(!known.add(url)) continue
                val gid=if(group.isBlank()) "" else groups.getOrPut(group) { UUID.randomUUID().toString().also { store.queue("group",it,JSONObject().put("title",group).put("order",groups.size)) } }
                store.queue("subscription",UUID.randomUUID().toString(),JSONObject().put("url",url).put("title",title).put("enabled",true).put("order",known.size)
                    .put("group_ids",JSONArray().apply { if(gid.isNotBlank()) put(gid) }))
                count++
            }
        }
        refresh("已导入 $count 个订阅");count
    }
    fun exportOpml(): ByteArray {
        val groups=store.view("group").associate { it.getString("id") to it.getJSONObject("data").getString("title") }
        val subs=store.view("subscription").groupBy { it.getJSONObject("data").optJSONArray("group_ids")?.optString(0).orEmpty() }
        val xml=buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?><opml version=\"2.0\"><head><title>grass</title></head><body>")
            for((group,list) in subs) {
                val title=groups[group]
                if(title!=null) append("<outline text=\"${escape(title)}\">")
                for(sub in list) { val d=sub.getJSONObject("data");append("<outline type=\"rss\" text=\"${escape(d.optString("title"))}\" xmlUrl=\"${escape(d.getString("url"))}\"/>") }
                if(title!=null) append("</outline>")
            }
            append("</body></opml>")
        }
        return xml.toByteArray()
    }
}
fun safeError(e: Exception): String = when(e) {
    is ApiError -> e.message.orEmpty()
    is javax.net.ssl.SSLException -> "HTTPS 证书校验失败，请核对服务器地址或证书是否已更换"
    is java.net.SocketTimeoutException -> "网络超时，已保留本地内容和待同步修改"
    is java.net.UnknownHostException -> "无法解析服务器地址，请检查网络"
    is IllegalArgumentException, is IllegalStateException -> e.message?.take(160).orEmpty()
    else -> "网络或内容读取失败，已保留本地数据，请稍后重试"
}
class MyRssApp : Application() {
    val repo by lazy { Repository(this) }
    override fun onCreate() {
        super.onCreate()
        val job=JobInfo.Builder(2710,ComponentName(this,SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(60*60*1000L).setBackoffCriteria(60_000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        getSystemService(JobScheduler::class.java).schedule(job)
    }
}
class SyncJob : JobService() {
    private var work: Job?=null
    override fun onStartJob(params: JobParameters): Boolean {
        work=CoroutineScope(SupervisorJob()+Dispatchers.IO).launch {
            (application as MyRssApp).repo.sync();jobFinished(params,false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel();return true }
}
