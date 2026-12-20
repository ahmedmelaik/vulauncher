package dev.vulcanlauncher.importer

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.home.forgetDecoFonts
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.DECO
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.toReadable
import dev.vulcanlauncher.toastMissing
import java.io.File
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject

// Themes (.vtheme): a zip holding theme.json, a wallpaper, fonts and pictures. Applying one replaces the home layout
// with the theme's (its decorations and apps by role), merges its settings, colours the icons and sets the wallpaper.
// The layout it replaces is saved as an automatic backup first, as a restore does. Format: themes/README.md.

const val THEME_FORMAT = "vulauncher-theme-1"

/** data key: the icon colours a theme asked for, {"bg":["#RRGGBB",...],"fg":"#RRGGBB"}; absent for the app's own. */
const val THEME_ICONS = "themeIcons"

private const val MAX_THEME_BYTES = 40L shl 20
private const val MAX_THEME_FILES = 64

/** A theme unpacked under filesDir/themes/<id>/. */
class UnpackedTheme(val dir: String, val json: JSONObject)

/** Unpacks the theme at [uri] into filesDir/themes/<id>/, replacing an older copy. Throws on a file that isn't one. */
fun unpackTheme(context: Context, uri: Uri): UnpackedTheme {
    val files = HashMap<String, ByteArray>()
    var total = 0L
    val stream = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not open file")
    ZipInputStream(stream.buffered()).use { zip ->
        while (true) {
            val e = zip.nextEntry ?: break
            if (e.isDirectory) continue
            val name = e.name.replace('\\', '/').trimStart('/')
            // Only plain relative names: nothing climbs out of the theme's folder.
            require(name.split('/').none { it == ".." || it.isEmpty() }) { "Bad file name in theme: $name" }
            require(files.size < MAX_THEME_FILES) { "Too many files in theme" }
            val bytes = zip.readBytes()
            total += bytes.size
            require(total <= MAX_THEME_BYTES) { context.getString(R.string.backup_too_large) }
            files[name] = bytes
        }
    }
    val json =
        files["theme.json"]?.let { JSONObject(it.decodeToString().removePrefix("\uFEFF")) }
            ?: throw IllegalArgumentException(context.getString(R.string.theme_not_a_theme))
    require(json.optString("format") == THEME_FORMAT) { context.getString(R.string.theme_not_a_theme) }
    val id = json.optString("id").lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    require(id.isNotEmpty()) { context.getString(R.string.theme_not_a_theme) }
    val dir = File(context.filesDir, "themes/$id")
    dir.deleteRecursively()
    for ((name, bytes) in files) File(dir, name).apply { parentFile?.mkdirs() }.writeBytes(bytes)
    forgetDecoFonts()
    return UnpackedTheme("themes/$id", json)
}

/** Keywords in package names for roles no intent names. */
private val ROLE_WORDS =
    mapOf(
        "video" to listOf("youtube", "video", "netflix"),
        "notes" to listOf("keep", "notes", "notepad", "memo"),
        "files" to listOf("documentsui", "files", "filemanager", "myfiles"),
        "gallery" to listOf("photos", "gallery"),
        "clock" to listOf("deskclock", "clock"),
        "store" to listOf("vending", "fdroid", "store"),
        "music" to listOf("music", "spotify", "player"),
    )

private fun roleIntent(role: String): Intent? {
    fun main(category: String) = Intent(Intent.ACTION_MAIN).addCategory(category)
    return when (role) {
        "phone" -> Intent(Intent.ACTION_DIAL)
        "messages" -> main(Intent.CATEGORY_APP_MESSAGING)
        "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        "browser" -> main(Intent.CATEGORY_APP_BROWSER)
        "gallery" -> main(Intent.CATEGORY_APP_GALLERY)
        "music" -> main(Intent.CATEGORY_APP_MUSIC)
        "maps" -> main(Intent.CATEGORY_APP_MAPS)
        "email" -> main(Intent.CATEGORY_APP_EMAIL)
        "calendar" -> main(Intent.CATEGORY_APP_CALENDAR)
        "contacts" -> main(Intent.CATEGORY_APP_CONTACTS)
        "calculator" -> main(Intent.CATEGORY_APP_CALCULATOR)
        "files" -> if (android.os.Build.VERSION.SDK_INT >= 29) main(Intent.CATEGORY_APP_FILES) else null
        "settings" -> Intent(Settings.ACTION_SETTINGS)
        "clock" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
        "store" -> Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=dev.vulcanlauncher"))
        else -> null
    }
}

/**
 * The installed app for a theme's [candidates] (packages, or role:<name>), the first one found that [used] doesn't
 * hold yet. Main profile only.
 */
fun themeApp(context: Context, candidates: List<String>, apps: List<App>, used: Set<String>): App? {
    val owner = apps.minOfOrNull { it.serial } ?: return null
    val main = apps.filter { it.serial == owner }
    fun free(pkg: String) = main.firstOrNull { it.pkg == pkg && it.key !in used }
    for (c in candidates) {
        if (!c.startsWith("role:")) {
            free(c)?.let {
                return it
            }
            continue
        }
        val role = c.removePrefix("role:")
        roleIntent(role)?.let { intent ->
            val pm = context.packageManager
            val pkgs =
                listOfNotNull(pm.resolveActivity(intent, 0)?.activityInfo?.packageName?.takeIf { it != "android" }) +
                    pm.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }
            pkgs.firstNotNullOfOrNull(::free)?.let {
                return it
            }
        }
        ROLE_WORDS[role]?.let { words ->
            main.firstOrNull { a -> a.key !in used && words.any { a.pkg.lowercase().contains(it) } }?.let {
                return it
            }
        }
    }
    return null
}

/** A theme decoration's spec with its files' paths made relative to filesDir, ready for Item.label. */
fun themeDecoSpec(deco: JSONObject, dir: String, fonts: JSONObject?): JSONObject {
    val o = JSONObject(deco.toString())
    o.optString("font").takeIf { it.isNotEmpty() }?.let { f -> fonts?.optString(f)?.takeIf { it.isNotEmpty() }?.let { o.put("font", "file:$dir/$it") } }
    o.optString("image").takeIf { it.isNotEmpty() }?.let { o.put("image", "$dir/$it") }
    return o
}

/**
 * The backup document that applies [theme] over [current] (Store.export's): its settings merged into the current
 * ones, its items as the whole home layout, the rest (drawer, hidden apps, groups) kept.
 */
fun themedBackup(context: Context, current: String, theme: UnpackedTheme, apps: List<App>): String {
    val t = theme.json
    val root = JSONObject(current)
    val grid = t.optJSONObject("grid") ?: JSONObject()
    val settings = root.optJSONObject("settings") ?: JSONObject()
    t.optJSONObject("settings")?.let { s -> s.keys().forEach { settings.put(it, s.get(it).toString()) } }
    settings.put("cols", grid.optInt("cols", 4).coerceIn(2, 12).toString())
    settings.put("rows", grid.optInt("rows", 9).coerceIn(3, 12).toString())
    settings.put("subgrid", "on")
    settings.put("pages", "1")
    settings.put("defaultPage", "0")
    root.put("settings", settings)
    val used = HashSet<String>()
    val items = ArrayList<Item>()
    val list = t.optJSONArray("items") ?: JSONArray()
    for (n in 0 until list.length()) {
        val o = list.optJSONObject(n) ?: continue
        val x = o.optInt("x")
        val y = o.optInt("y")
        val w = o.optInt("w", 2)
        val h = o.optInt("h", 2)
        val page = o.optInt("page", 0)
        o.optJSONObject("deco")?.let { d ->
            items += Item(page, x, y, w, h, action = DECO, label = themeDecoSpec(d, theme.dir, t.optJSONObject("fonts")).toString())
        }
        o.optJSONArray("apps")?.let { a ->
            val candidates = (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
            themeApp(context, candidates, apps, used)?.let { app ->
                used += app.key
                items += Item(page, x, y, w, h, pkg = app.pkg, cls = app.cls, user = app.serial)
            }
        }
    }
    root.put(
        "home",
        JSONObject().put("sub", 2).put("pages", 1).put("defaultPage", 0).put("items", JSONArray(items.map { it.toReadable() })),
    )
    val data = root.optJSONObject("data") ?: JSONObject()
    val icons = t.optJSONObject("icons")
    if (icons != null && icons.optBoolean("mono")) data.put(THEME_ICONS, icons.toString()) else data.remove(THEME_ICONS)
    root.put("data", data)
    return root.toString()
}

/**
 * Applies the theme at [uri]: unpacks it, replaces home's layout and settings through a restore (an automatic backup
 * keeps the old ones), sets its wallpaper, then [restart]s home.
 */
fun VulcanActivity.applyTheme(uri: Uri, restart: () -> Unit) {
    val apps = home.repo.apps.values.toList()
    val main = home.repo::mainActivity
    Thread {
            val result = runCatching {
                val theme = unpackTheme(this, uri)
                val json = themedBackup(this, store.export(apps), theme, apps)
                val restored = store.import(json, main)
                theme.json.optString("wallpaper").takeIf { it.isNotEmpty() }?.let { w ->
                    runCatching {
                        File(filesDir, "${theme.dir}/$w").inputStream().use {
                            WallpaperManager.getInstance(this).setStream(it, null, true, WallpaperManager.FLAG_SYSTEM)
                        }
                    }
                }
                restored to theme.json.optString("name")
            }
            runOnUiThread {
                result
                    .onSuccess { (restored, name) ->
                        home.widgetFlow.dropForeignWidgets()
                        if (restored.replacedLayout) toastMissing()
                        toast(R.string.theme_applied, name)
                        restart()
                    }
                    .onFailure { toast(R.string.theme_failed, it.message) }
            }
        }
        .start()
}
