package com.voiceasistanttv.stt

import android.app.SearchManager
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.util.Log
import org.xmlpull.v1.XmlPullParser

/**
 * Android TV search providers: the apps that publish search results to the system's global search
 * (an `android.app.searchable` activity with a `searchSuggestAuthority`, the content provider that Android TV's search
 * screen asks). The same discovery and query rules as Android's SearchManager, with ordinary app permissions only
 * (no root, no system signature):
 *
 * - Discovery: activities that handle `android.intent.action.SEARCH` and carry `android.app.searchable` metadata.
 * - Query: `content://<authority>[/<path>]/search_suggest_query[/<text>]?limit=N`, selection args when the app asks for them.
 * - Providers that require `android.permission.GLOBAL_SEARCH` (granted only to system apps) cannot be read by a normal
 *   app. For those, and for apps without a provider, [openSearch] opens the app's own search screen with the text.
 */
object TvSearch {
    private const val TAG = "VoiceTV"
    private const val SEARCHABLE = "android.app.searchable"
    private const val QUERY_TIMEOUT_MS = 6000L
    private const val PROBE_TEXT = "news"

    /** Debug builds: log the columns and the first row of each answer (search results only, no user data). */
    @Volatile
    var debugLog = false

    class Provider(
        val pkg: String,
        val label: String,
        /** The app's searchable activity: target of [openSearch]. */
        val activity: ComponentName,
        val authority: String?,
        val path: String?,
        val selection: String?,
        val intentAction: String?,
        val intentData: String?,
        /** Marked by the app for the system's global search. */
        val global: Boolean
    )

    enum class Access {
        /** The results can be read and shown as cards. */
        OPEN,

        /** The provider needs a permission a normal app cannot have: only the app's own search screen can be opened. */
        LOCKED,

        /** The app takes search requests but publishes no results. */
        NO_PROVIDER,

        /** The provider answered with an error or did not answer in time. */
        FAILED
    }

    class Item(
        val title: String,
        val subtitle: String,
        val image: String?,
        val intent: Intent,
        /** Package of the provider app. */
        val pkg: String = "",
        /** YouTube video id read from a YouTube thumbnail URL (i.ytimg.com/vi/<id>/…), or null. */
        val youtubeId: String? = null
    )

    class Outcome(val access: Access, val items: List<Item> = emptyList(), val error: String? = null)

    // ------------------------------------------------------------------ discovery

    /** Search providers of the installed apps (this app left out), sorted by name. */
    fun discover(ctx: Context): List<Provider> {
        val pm = ctx.packageManager
        val acts = try {
            pm.queryIntentActivities(Intent(Intent.ACTION_SEARCH), PackageManager.GET_META_DATA)
        } catch (e: Exception) {
            Log.w(TAG, "tv-search: discovery failed: ${e.message}")
            return emptyList()
        }
        val out = LinkedHashMap<String, Provider>()
        for (ri in acts) {
            val ai = ri.activityInfo ?: continue
            if (ai.packageName == ctx.packageName || !ai.exported || !ai.enabled || !ai.applicationInfo.enabled) continue
            val p = parse(ctx, ai) ?: continue
            // One entry per app; prefer the activity that has a provider.
            val old = out[p.pkg]
            if (old == null || (old.authority == null && p.authority != null)) out[p.pkg] = p
        }
        return out.values.sortedBy { it.label.lowercase() }
    }

    /** Only the enabled ones, in discovery order. */
    fun enabled(ctx: Context): List<Provider> {
        val on = Config.tvProviders
        if (on.isEmpty()) return emptyList()
        return discover(ctx).filter { it.pkg in on }
    }

    private fun parse(ctx: Context, ai: ActivityInfo): Provider? {
        val pm = ctx.packageManager
        val appLabel = try {
            ai.applicationInfo.loadLabel(pm).toString()
        } catch (_: Exception) {
            ai.packageName
        }
        var authority: String? = null
        var path: String? = null
        var selection: String? = null
        var action: String? = null
        var data: String? = null
        var global = false
        try {
            // No searchable metadata: not a search app (test shims, intent catchers that take every action).
            val x = ai.loadXmlMetaData(pm, SEARCHABLE) ?: return null
            try {
                val res = pm.getResourcesForApplication(ai.applicationInfo)
                var ev = x.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && x.name == "searchable") {
                        for (i in 0 until x.attributeCount) {
                            fun value(): String? {
                                val ref = x.getAttributeResourceValue(i, 0)
                                return if (ref != 0) try {
                                    res.getString(ref)
                                } catch (_: Exception) {
                                    null
                                } else x.getAttributeValue(i)
                            }
                            when (x.getAttributeNameResource(i)) {
                                android.R.attr.searchSuggestAuthority -> authority = value()
                                android.R.attr.searchSuggestPath -> path = value()
                                android.R.attr.searchSuggestSelection -> selection = value()
                                android.R.attr.searchSuggestIntentAction -> action = value()
                                android.R.attr.searchSuggestIntentData -> data = value()
                                android.R.attr.includeInGlobalSearch -> global = x.getAttributeBooleanValue(i, false)
                            }
                        }
                        break
                    }
                    ev = x.next()
                }
            } finally {
                x.close() // XmlResourceParser is AutoCloseable only from API 26
            }
        } catch (e: Exception) {
            Log.w(TAG, "tv-search: ${ai.packageName}: searchable metadata unreadable: ${e.message}")
            return null
        }
        return Provider(
            ai.packageName, appLabel, ComponentName(ai.packageName, ai.name),
            authority?.takeIf { it.isNotBlank() }, path?.takeIf { it.isNotBlank() }, selection?.takeIf { it.isNotBlank() },
            action?.takeIf { it.isNotBlank() }, data?.takeIf { it.isNotBlank() }, global
        )
    }

    // ------------------------------------------------------------------ query

    /** Can this app read the provider's results? Blocking (up to a few seconds): call off the main thread. */
    fun probe(ctx: Context, p: Provider): Outcome = search(ctx, p, PROBE_TEXT, 1)

    /** Results for [text]. Blocking: call off the main thread. */
    fun search(ctx: Context, p: Provider, text: String, limit: Int = 12): Outcome {
        val authority = p.authority ?: return Outcome(Access.NO_PROVIDER)
        val b = Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT).authority(authority)
        p.path?.let { b.appendEncodedPath(it) }
        b.appendPath(SearchManager.SUGGEST_URI_PATH_QUERY)
        val args: Array<String>? = if (p.selection != null) arrayOf(text) else {
            b.appendPath(text)
            null
        }
        b.appendQueryParameter(SearchManager.SUGGEST_PARAMETER_LIMIT, limit.toString())
        val uri = b.build()

        val cancel = CancellationSignal()
        var result: Outcome? = null
        val t = Thread({
            result = try {
                val client = ctx.contentResolver.acquireUnstableContentProviderClient(uri)
                if (client == null) Outcome(Access.FAILED, error = "provider not found")
                else try {
                    client.query(uri, null, p.selection, args, null, cancel).use { c ->
                        if (c == null) Outcome(Access.OPEN) else Outcome(Access.OPEN, read(c, p, text, limit))
                    }
                } finally {
                    client.close()
                }
            } catch (e: SecurityException) {
                Outcome(Access.LOCKED, error = e.message)
            } catch (e: Exception) {
                Outcome(Access.FAILED, error = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
            }
        }, "VoiceTV-tvsearch")
        t.isDaemon = true
        val t0 = System.currentTimeMillis()
        t.start()
        t.join(QUERY_TIMEOUT_MS)
        if (t.isAlive) {
            cancel.cancel()
            Log.w(TAG, "tv-search: ${p.pkg}: no answer in ${QUERY_TIMEOUT_MS} ms")
            return Outcome(Access.FAILED, error = "timeout")
        }
        if (debugLog) Log.d(TAG, "tv-search: ${p.pkg}: searchable authority=${p.authority} path=${p.path} selection=${p.selection} action=${p.intentAction} data=${p.intentData} activity=${p.activity.className}")
        val r = result ?: Outcome(Access.FAILED, error = "no result")
        Log.i(TAG, "tv-search: ${p.pkg}: ${r.access}, ${r.items.size} items, ${System.currentTimeMillis() - t0} ms")
        return r
    }

    private fun read(c: Cursor, p: Provider, query: String, limit: Int): List<Item> {
        fun col(name: String) = c.getColumnIndex(name)
        val iText1 = col(SearchManager.SUGGEST_COLUMN_TEXT_1)
        val iText2 = col(SearchManager.SUGGEST_COLUMN_TEXT_2)
        val iYear = col(SearchManager.SUGGEST_COLUMN_PRODUCTION_YEAR)
        val iCard = col(SearchManager.SUGGEST_COLUMN_RESULT_CARD_IMAGE)
        val iIcon = col(SearchManager.SUGGEST_COLUMN_ICON_1)
        val iAction = col(SearchManager.SUGGEST_COLUMN_INTENT_ACTION)
        val iData = col(SearchManager.SUGGEST_COLUMN_INTENT_DATA)
        val iDataId = col(SearchManager.SUGGEST_COLUMN_INTENT_DATA_ID)
        val iExtra = col(SearchManager.SUGGEST_COLUMN_INTENT_EXTRA_DATA)
        val iQuery = col(SearchManager.SUGGEST_COLUMN_QUERY)
        fun str(i: Int): String? = if (i < 0) null else try {
            // Some providers write the text "null" for an empty value (SmartTube's production year).
            c.getString(i)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        } catch (_: Exception) {
            null
        }

        if (debugLog) Log.d(TAG, "tv-search: ${p.pkg}: columns=${c.columnNames.joinToString(",")}")
        val out = ArrayList<Item>()
        while (out.size < limit && c.moveToNext()) {
            if (debugLog) Log.d(
                TAG, "tv-search: ${p.pkg}: row " + c.columnNames.indices.joinToString(" | ") { i ->
                    c.columnNames[i] + "=" + (try { c.getString(i) } catch (_: Exception) { "?" })?.take(80)
                }
            )
            val title = str(iText1) ?: continue
            val sub = listOfNotNull(str(iText2), str(iYear)).joinToString("  ·  ")
            val image = image(p, str(iCard) ?: str(iIcon))
            // Intent rules of SearchManager: the row's values first, then the searchable's defaults.
            val action = str(iAction) ?: p.intentAction ?: Intent.ACTION_SEARCH
            var data = str(iData) ?: p.intentData
            // As SearchManager: the id is appended to a base URI; without one it is not used.
            val id = str(iDataId)
            if (data != null && id != null) data = data + "/" + Uri.encode(id)
            // As SearchDialog.createIntent: sent explicitly to the app's searchable activity. The row actions are often
            // private ("GLOBALSEARCH", "search/<id>") and match no intent filter, so an implicit intent would not resolve.
            val intent = Intent(action).setComponent(p.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            data?.let { intent.data = Uri.parse(it) }
            str(iExtra)?.let { intent.putExtra(SearchManager.EXTRA_DATA_KEY, it) }
            val q = str(iQuery) ?: query
            intent.putExtra(SearchManager.QUERY, q).putExtra(SearchManager.USER_QUERY, query)
            out.add(Item(title, sub, image, intent, p.pkg, image?.let { YT_THUMB.find(it)?.groupValues?.get(1) }))
        }
        return out
    }

    /** Image column values: a URL, a content/resource URI, or a bare resource id of the provider's app. */
    private fun image(p: Provider, v: String?): String? {
        if (v.isNullOrBlank()) return null
        if (v.contains("://") || v.startsWith("content:") || v.startsWith("android.resource:")) return v
        return if (v.all { it.isDigit() } && v != "0") "android.resource://${p.pkg}/$v" else null
    }

    // ------------------------------------------------------------------ opening

    private val YT_THUMB = Regex("""^https?://i\d?\.ytimg\.com/vi(?:_webp)?/([A-Za-z0-9_-]{11})/""")

    /**
     * Opens a result. A YouTube client (SmartTube) gets the video's watch link when the card shows a YouTube thumbnail:
     * SmartTube resolves its own result ids from an in-memory list (gone if it was restarted) and opens the *channel* of
     * entries without a plain video id (YouTube Movies), a page that never finishes loading.
     */
    fun open(ctx: Context, item: Item): Boolean {
        val id = item.youtubeId
        if (id != null && item.pkg.isNotEmpty()) {
            val watch = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id"))
                .setPackage(item.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val canOpen = try {
                ctx.packageManager.queryIntentActivities(watch, 0).isNotEmpty()
            } catch (_: Exception) {
                false
            }
            if (canOpen && start(ctx, watch)) {
                Log.i(TAG, "tv-search: ${item.pkg}: opened as a YouTube watch link")
                return true
            }
        }
        return start(ctx, item.intent)
    }

    /**
     * Apps whose search intent does not lead to their search page, with a link that does. Hotstar answers ACTION_SEARCH
     * with its home screen and ignores every search text it is given (checked: search_query, q, query, searchQuery), but
     * this link opens its search page, where [InjectorService.fillSearch] can type the words.
     */
    private val SEARCH_PAGES = mapOf("in.startv.hotstar" to "https://www.hotstar.com/in/explore")

    /** Opens the app's own search screen with [text] (works for every provider, also the ones that cannot be read). */
    fun openSearch(ctx: Context, p: Provider, text: String): Boolean {
        SEARCH_PAGES[p.pkg]?.let { link ->
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(p.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (start(ctx, i)) return true
        }
        return start(
            ctx,
            Intent(Intent.ACTION_SEARCH).setComponent(p.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(SearchManager.QUERY, text).putExtra(SearchManager.USER_QUERY, text)
        )
    }

    private fun start(ctx: Context, i: Intent): Boolean = try {
        ctx.startActivity(i)
        true
    } catch (e: Exception) {
        Log.w(TAG, "tv-search: could not open ${i.component?.flattenToShortString()}: ${e.javaClass.simpleName}")
        false
    }

    fun accessLabel(a: Access): String = when (a) {
        Access.OPEN -> Lang.s(R.string.tvs_open)
        Access.LOCKED -> Lang.s(R.string.tvs_locked)
        Access.NO_PROVIDER -> Lang.s(R.string.tvs_no_provider)
        Access.FAILED -> Lang.s(R.string.tvs_failed)
    }
}
