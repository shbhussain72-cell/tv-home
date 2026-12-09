package com.shabbir.tvhome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import org.json.JSONObject
import java.io.File

data class Photo(val file: File, val topic: String, val title: String, val credit: String)

/** Slideshow photos live in the app's external files dir: the "photos" folder holds JPEGs plus credits.json. */
object Photos {
    fun dir(c: Context): File = File(c.getExternalFilesDir(null), "photos").apply { mkdirs() }

    @Volatile private var cached: List<Photo>? = null
    /** When set, the slideshow shows only these topics (used by the Orbit layout). */
    @Volatile var topicOverride: List<String>? = null
    private var cachedTopics: List<String> = emptyList()

    fun invalidate() { cached = null }

    fun list(c: Context): List<Photo> {
        val topics = topicOverride ?: Prefs.topics
        cached?.let { if (topics == cachedTopics) return it }
        val d = dir(c)
        val credits = try { JSONObject(File(d, "credits.json").readText()) } catch (_: Exception) { JSONObject() }
        val all = (d.listFiles { f -> f.name.endsWith(".jpg", true) } ?: emptyArray()).map { f ->
            val topic = f.name.substringBefore('-').lowercase()
            val m = credits.optJSONObject(f.name)
            val title = cleanTitle(m?.optString("title").orEmpty()).ifBlank { if (topic == "user") "Your photo" else Prefs.TOPIC_NAMES[topic].orEmpty() }
            val src = m?.optString("source").orEmpty()
            val lic = m?.optString("license").orEmpty()
            val credit = listOf(src, lic).filter { it.isNotBlank() }.joinToString(" · ")
            Photo(f, topic, title, credit)
        }
        val filtered = all.filter { it.topic in topics }.ifEmpty { all }
        cached = filtered.shuffled(); cachedTopics = topics
        return cached!!
    }

    /** Wikimedia titles are often file names: drop those, tidy the rest. */
    private fun cleanTitle(raw: String): String {
        val s = raw.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        val digits = s.count { it.isDigit() }
        if (s.isEmpty() || digits > 6 || Regex("(?i)(img|dsc|dji|edit|fused|stitch|pano)").containsMatchIn(s)) return ""
        return s.replace(Regex("\\s*\\(.*?\\)"), "").replace(Regex("\\s*-\\s*\\d+$"), "").take(48)
    }

    fun count(c: Context) = (dir(c).listFiles { f -> f.name.endsWith(".jpg", true) } ?: emptyArray()).size

    /** Decode at screen size in RGB_565 to keep memory low on this 512 MB TV. */
    fun decode(p: Photo, w: Int = 1280, h: Int = 720): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(p.file.path, o)
        var s = 1; while (o.outWidth / (s * 2) >= w && o.outHeight / (s * 2) >= h) s *= 2
        BitmapFactory.decodeFile(p.file.path, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.RGB_565 })
    } catch (_: Throwable) { null }

    /** Save an uploaded photo: centre-crop to 16:9, 1280x720 JPEG. */
    fun saveUpload(c: Context, bytes: ByteArray): String? {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val w = src.width; val h = src.height
        val crop = if (w * 9 > h * 16) Rect(((w - h * 16 / 9) / 2), 0, ((w + h * 16 / 9) / 2), h)
                   else Rect(0, ((h - w * 9 / 16) / 2), w, ((h + w * 9 / 16) / 2))
        val out = Bitmap.createBitmap(1280, 720, Bitmap.Config.RGB_565)
        Canvas(out).drawBitmap(src, crop, Rect(0, 0, 1280, 720), Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        val f = File(dir(c), "user-${System.currentTimeMillis()}.jpg")
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        out.recycle()
        invalidate()
        return f.name
    }
}
