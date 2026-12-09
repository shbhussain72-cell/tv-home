package com.shabbir.tvhome

import android.content.Context
import android.content.SharedPreferences
import java.security.SecureRandom

/** All settings in one place. The phone remote and the TV both read and write these keys. */
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        if (::sp.isInitialized) return
        sp = c.applicationContext.getSharedPreferences("tvhome", Context.MODE_PRIVATE)
        if (!sp.contains("pin")) sp.edit().putString("pin", (1000 + SecureRandom().nextInt(9000)).toString()).apply()
        if (!sp.contains("token")) sp.edit().putString("token", randomToken()).apply()
    }

    fun randomToken(): String {
        val b = ByteArray(16); SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    val raw get() = sp
    fun listen(l: SharedPreferences.OnSharedPreferenceChangeListener) = sp.registerOnSharedPreferenceChangeListener(l)
    fun unlisten(l: SharedPreferences.OnSharedPreferenceChangeListener) = sp.unregisterOnSharedPreferenceChangeListener(l)

    fun str(k: String, d: String) = sp.getString(k, d) ?: d
    fun int(k: String, d: Int) = sp.getInt(k, d)
    fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    fun long(k: String, d: Long) = sp.getLong(k, d)
    fun set(k: String, v: Any?) {
        val e = sp.edit()
        when (v) {
            null -> e.remove(k)
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            else -> e.putString(k, v.toString())
        }
        e.apply()
    }
    fun list(k: String): List<String> = str(k, "").split(',').filter { it.isNotBlank() }
    fun setList(k: String, v: List<String>) = set(k, v.joinToString(","))

    // Typed accessors with the agreed defaults
    val layout get() = str("layout", "carousel")          // carousel|cinema|neon|dock|magazine|orbit
    val theme get() = str("theme", "luxury")              // luxury|neon
    val clock24 get() = bool("clock24", false)
    val weatherOn get() = bool("weather", true)
    val greetingOn get() = bool("greeting", true)
    val city get() = str("city", "Mumbai")
    val lat get() = str("lat", "19.076").toDouble()
    val lon get() = str("lon", "72.8777").toDouble()
    val bootTarget get() = str("boot", "home")            // home|hdmi|youtube|livetv
    val topics get() = list("topics").ifEmpty { ALL_TOPICS }
    val speedSec get() = int("speed", 10)
    val zoom get() = bool("zoom", true)
    val credits get() = bool("credits", true)
    val saverMin get() = int("saver", 10)                 // 0 = off
    val saverStyle get() = str("sstyle", "photo")         // photo|weather|clock|video
    val bedtime get() = str("bedtime", "off")             // off|23:00|00:00|01:00
    val volLimit get() = int("vlimit", 0)                 // 0 = off, else percent
    val pointer get() = bool("pointer", false)
    val haptic get() = bool("haptic", true)
    val mirror get() = bool("mirror", true)   // live TV picture behind the phone swipe area
    val awake get() = bool("awake", false)
    val pin get() = str("pin", "0000")
    val token get() = str("token", "")
    val kids get() = bool("kids", false)
    val kidsApps get() = list("kidsApps")
    val locked get() = list("locked")
    val limitMin get() = int("limit", 0)                  // daily screen-time limit, 0 = off

    val ALL_TOPICS = listOf("skyline", "city", "landscape", "waterfall", "space", "art", "car", "bike", "user")
    val TOPIC_NAMES = mapOf("skyline" to "Skylines", "city" to "Cities", "landscape" to "Nature", "waterfall" to "Waterfalls",
        "space" to "Space", "art" to "Art", "car" to "Cars", "bike" to "Bikes", "user" to "My photos")
}
