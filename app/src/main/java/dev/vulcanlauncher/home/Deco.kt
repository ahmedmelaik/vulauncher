package dev.vulcanlauncher.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.icons.Symbol
import dev.vulcanlauncher.model.Item
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

// Theme decorations: the texts, pictures, battery rings and buttons a theme (.vtheme) places on home. Each is a home
// item (action "deco") that moves, resizes and goes like a widget; its look is the JSON in Item.label.

/** A decoration's look, read from its JSON. Colours are #RRGGBB or #AARRGGBB; sizes in dp, text sizes in sp. */
class DecoSpec(o: JSONObject) {
    val text = o.optString("text")
    val caption = o.optString("caption")
    /** "file:<path under filesDir>" for a theme's own font, or a system family ("sans-serif-medium"). */
    val font = o.optString("font")
    /** Text size in sp; 0 fills the space. Text that doesn't fit shrinks. */
    val size = o.optDouble("size", 16.0).toFloat()
    val color = color(o, "color", Color.WHITE)
    val align = o.optString("align", "start")
    val valign = o.optString("valign", "center")
    val spacing = o.optDouble("spacing", 0.0).toFloat()
    val upper = o.optBoolean("upper")
    val lineHeight = o.optDouble("lineHeight", 1.1).toFloat()
    val bg = color(o, "bg", Color.TRANSPARENT)
    val radius = o.optDouble("radius", 0.0).toFloat()
    val stroke = o.optDouble("stroke", 0.0).toFloat()
    val strokeColor = color(o, "strokeColor", Color.WHITE)
    val padding = o.optDouble("padding", 0.0).toFloat()
    val margin = o.optDouble("margin", 0.0).toFloat()
    /** A soft shadow under the background, its blur in dp; [light] adds a pale one above-left (a raised, soft look). */
    val shadow = o.optDouble("shadow", 0.0).toFloat()
    val shadowColor = color(o, "shadowColor", 0x40000000)
    val light = color(o, "light", Color.TRANSPARENT)
    /** A picture's path under filesDir. */
    val image = o.optString("image")
    /** "battery": a ring filled to the battery level. */
    val ring = o.optString("ring")
    val ringColor = color(o, "ringColor", Color.WHITE)
    val trackColor = color(o, "trackColor", 0x33FFFFFF)
    val ringWidth = o.optDouble("ringWidth", 3.0).toFloat()
    /** One of the launcher's symbols (search, flashlight, clock...), drawn before the text. */
    val symbol = o.optString("symbol")
    val symbolColor = color(o, "symbolColor", color)
    val symbolBg = color(o, "symbolBg", Color.TRANSPARENT)
    /** What a tap does: calendar, alarms, gallery, music, or any action code (search, drawer, flashlight, app:...). */
    val tap = o.optString("tap")

    companion object {
        fun color(o: JSONObject, key: String, default: Int) =
            o.optString(key).takeIf { it.isNotEmpty() }?.let { runCatching { Color.parseColor(it) }.getOrNull() }
                ?: default

        fun of(item: Item) = runCatching { DecoSpec(JSONObject(item.label)) }.getOrNull()
    }
}

/** Fills a decoration's text: {t:<date pattern>}, {battery}, {status} and {greeting}. */
fun decoText(context: Context, template: String, now: Date, battery: Int, status: Int): String {
    val hour = java.util.Calendar.getInstance().apply { time = now }.get(java.util.Calendar.HOUR_OF_DAY)
    val greeting =
        when (hour) {
            in 5..11 -> R.string.deco_morning
            in 12..17 -> R.string.deco_afternoon
            in 18..22 -> R.string.deco_evening
            else -> R.string.deco_night
        }
    val state =
        when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> R.string.deco_charging
            BatteryManager.BATTERY_STATUS_FULL -> R.string.deco_full
            else -> R.string.deco_discharging
        }
    return Regex("\\{t:([^}]*)\\}")
        .replace(template) { m ->
            runCatching { SimpleDateFormat(m.groupValues[1], Locale.getDefault()).format(now) }
                .getOrDefault(m.value)
        }
        .replace("{battery}", if (battery >= 0) battery.toString() else "–")
        .replace("{status}", context.getString(state))
        .replace("{greeting}", context.getString(greeting))
}

private val fonts = HashMap<String, Typeface>()

fun decoTypeface(context: Context, font: String): Typeface =
    synchronized(fonts) {
        fonts.getOrPut(font) {
            when {
                font.startsWith("file:") ->
                    runCatching { Typeface.createFromFile(File(context.filesDir, font.removePrefix("file:"))) }
                        .getOrNull() ?: Typeface.DEFAULT
                font.isEmpty() -> Typeface.DEFAULT
                else -> Typeface.create(font, Typeface.NORMAL)
            }
        }
    }

/** Forgets the loaded fonts, after a theme replaced its files. */
fun forgetDecoFonts() = synchronized(fonts) { fonts.clear() }

class DecoView(context: Context, val spec: DecoSpec) : View(context) {
    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = decoTypeface(context, spec.font)
            color = spec.color
            letterSpacing = spec.spacing
        }
    private val captionPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = textPaint.typeface
            color = spec.color
            alpha = 200
            textSize = 9 * sp
            textAlign = Paint.Align.CENTER
        }
    private var battery = -1
    private var status = BatteryManager.BATTERY_STATUS_UNKNOWN
    private var shown = ""
    private var layout: StaticLayout? = null
    private var bitmap: Bitmap? = null
    private val box = RectF()
    private val clip = Path()

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_BATTERY_CHANGED) readBattery(i)
                refresh()
            }
        }

    private fun readBattery(i: Intent?) {
        i ?: return
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
        status = i.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
        val sticky =
            runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= 33)
                        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                    else context.registerReceiver(receiver, filter)
                }
                .getOrNull()
        readBattery(sticky)
        refresh()
    }

    override fun onDetachedFromWindow() {
        runCatching { context.unregisterReceiver(receiver) }
        super.onDetachedFromWindow()
    }

    private fun refresh() {
        val next =
            decoText(context, spec.text, Date(), battery, status).let {
                if (spec.upper) it.uppercase(Locale.getDefault()) else it
            }
        val changed = next != shown
        shown = next
        contentDescription = listOf(next, spec.caption).filter { it.isNotBlank() }.joinToString(", ")
        if (changed) {
            layout = null
            invalidate()
        } else if (spec.ring.isNotEmpty()) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layout = null
        bitmap = null
    }

    private fun symbolSize(inner: RectF) = minOf(inner.height(), 32 * dp)

    /** The text laid out to fit [width] × [height]: the spec's size, smaller until it fits. */
    private fun fit(width: Int, height: Float): StaticLayout? {
        if (shown.isEmpty() || width <= 0) return null
        var size = if (spec.size <= 0f) height else spec.size * sp
        val alignment =
            when (spec.align) {
                "center" -> Layout.Alignment.ALIGN_CENTER
                "end" -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_NORMAL
            }
        while (true) {
            textPaint.textSize = size
            val l =
                StaticLayout.Builder.obtain(shown, 0, shown.length, textPaint, width)
                    .setAlignment(alignment)
                    .setLineSpacing(0f, spec.lineHeight)
                    .setIncludePad(false)
                    .build()
            val widest = (0 until l.lineCount).maxOfOrNull { l.getLineWidth(it) } ?: 0f
            if (size <= 6 * sp || (l.height <= height && widest <= width + 1)) return l
            size *= 0.92f
        }
    }

    private fun picture(w: Int, h: Int): Bitmap? {
        if (spec.image.isEmpty() || w <= 0 || h <= 0) return null
        bitmap?.let {
            return it
        }
        val f = File(context.filesDir, spec.image)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
        bitmap = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
        return bitmap
    }

    override fun onDraw(canvas: Canvas) {
        val m = spec.margin * dp
        box.set(m, m, width - m, height - m)
        if (box.width() <= 0 || box.height() <= 0) return
        val r = minOf(spec.radius * dp, minOf(box.width(), box.height()) / 2)
        if (Color.alpha(spec.bg) > 0) {
            fill.color = spec.bg
            val blur = spec.shadow * dp
            if (blur > 0) {
                val off = blur / 2
                if (Color.alpha(spec.light) > 0) {
                    fill.setShadowLayer(blur, -off, -off, spec.light)
                    canvas.drawRoundRect(box, r, r, fill)
                }
                fill.setShadowLayer(blur, off, off, spec.shadowColor)
            }
            canvas.drawRoundRect(box, r, r, fill)
            fill.clearShadowLayer()
        }
        picture(box.width().toInt(), box.height().toInt())?.let { b ->
            canvas.save()
            clip.reset()
            clip.addRoundRect(box, r, r, Path.Direction.CW)
            canvas.clipPath(clip)
            val scale = maxOf(box.width() / b.width, box.height() / b.height)
            val sw = box.width() / scale
            val sh = box.height() / scale
            val src = Rect(((b.width - sw) / 2).toInt(), ((b.height - sh) / 2).toInt(), 0, 0)
            src.right = src.left + sw.toInt()
            src.bottom = src.top + sh.toInt()
            canvas.drawBitmap(b, src, box, fill.apply { color = Color.BLACK })
            canvas.restore()
        }
        if (spec.stroke > 0) {
            line.strokeWidth = spec.stroke * dp
            line.color = spec.strokeColor
            val half = line.strokeWidth / 2
            val sr = maxOf(0f, r - half)
            canvas.drawRoundRect(box.left + half, box.top + half, box.right - half, box.bottom - half, sr, sr, line)
        }
        val p = spec.padding * dp
        val inner = RectF(box.left + p, box.top + p, box.right - p, box.bottom - p)
        if (spec.ring == "battery") {
            val rw = spec.ringWidth * dp
            val d = minOf(inner.width(), inner.height()) - rw - 8 * dp
            if (d > 0) {
                val arc = RectF(inner.centerX() - d / 2, inner.centerY() - d / 2, inner.centerX() + d / 2, inner.centerY() + d / 2)
                line.strokeWidth = rw
                line.strokeCap = Paint.Cap.ROUND
                line.color = spec.trackColor
                canvas.drawOval(arc, line)
                line.color = spec.ringColor
                canvas.drawArc(arc, -90f, 360f * maxOf(0, battery) / 100f, false, line)
                line.strokeCap = Paint.Cap.BUTT
                // The ring's text sits inside it.
                val k = d * 0.62f
                inner.set(inner.centerX() - k / 2, inner.centerY() - k / 2, inner.centerX() + k / 2, inner.centerY() + k / 2)
            }
        }
        val captionH = if (spec.caption.isNotEmpty()) 14 * dp else 0f
        var textLeft = inner.left
        var textWidth = inner.width()
        val sym = if (spec.symbol.isNotEmpty()) symbolSize(inner) else 0f
        val gap = if (sym > 0) 10 * dp else 0f
        if (sym > 0) {
            textLeft += sym + gap
            textWidth -= sym + gap
        }
        val l = layout ?: fit(textWidth.toInt(), inner.height() - captionH).also { layout = it }
        val textW = l?.let { (0 until it.lineCount).maxOf { n -> it.getLineWidth(n) } } ?: 0f
        // A symbol and a centred text are centred together.
        val groupShift = if (sym > 0 && spec.align == "center") (textWidth - textW) / 2 else 0f
        if (sym > 0) {
            val cx = inner.left + groupShift + sym / 2
            val cy = inner.centerY()
            if (Color.alpha(spec.symbolBg) > 0) {
                fill.color = spec.symbolBg
                canvas.drawCircle(cx, cy, sym / 2, fill)
            }
            val s = (sym * if (Color.alpha(spec.symbolBg) > 0) 0.6f else 0.8f).toInt()
            Symbol(spec.symbol, spec.symbolColor, s).apply {
                setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
                draw(canvas)
            }
        }
        if (l != null) {
            val room = inner.height() - captionH
            val top =
                when (spec.valign) {
                    "top" -> inner.top
                    "bottom" -> inner.top + room - l.height
                    else -> inner.top + (room - l.height) / 2
                }
            canvas.save()
            canvas.translate(textLeft + (if (sym > 0 && spec.align == "center") groupShift - (textWidth - textW) / 2 else 0f), top)
            l.draw(canvas)
            canvas.restore()
        }
        if (captionH > 0) canvas.drawText(spec.caption, inner.centerX(), inner.bottom - 3 * dp, captionPaint)
    }
}

/** A decoration's view on home: drawn from its spec, a tap doing what the spec says. */
fun MainActivity.decoView(item: Item): View? {
    val spec = DecoSpec.of(item) ?: return null
    return DecoView(this, spec).apply {
        if (spec.tap.isNotEmpty() && spec.tap != "none")
            setOnClickListener {
                fun open(i: Intent) =
                    runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { toast(R.string.no_app_handles) }
                when (spec.tap) {
                    "calendar" -> open(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))
                    "gallery" -> open(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY))
                    "music" -> open(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))
                    "alarms" -> open(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))
                    else -> homeMenus.perform(spec.tap)
                }
            }
    }
}
