package com.irvingguerra.litedash.feature.music

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** El enlace TopWay se abre en un hilo y desde otro se pregunta si está vetado. */
class OpenGuardTest {
    private val prefs = MemoryPrefs()
    private val guard = OpenGuard(prefs, KEY)
    private val bootBefore = OpenGuard.boot

    @Before
    fun sameBoot() {
        OpenGuard.boot = { 5 }
    }

    @After
    fun restore() {
        OpenGuard.opening.remove(KEY)
        OpenGuard.boot = bootBefore
    }

    @Test
    fun openingRightNowIsNotBlocked() {
        guard.begin()
        // Otro objeto con la misma marca, como lo ve el hilo principal.
        assertFalse(OpenGuard(prefs, KEY).blocked)
        guard.end()
        assertFalse(guard.blocked)
        assertTrue(OpenGuard.opening.isEmpty())
    }

    @Test
    fun closedWhileOpeningIsStillBlocked() {
        guard.begin()
        // Otro proceso: lo que había en memoria se perdió y la marca del disco sigue.
        OpenGuard.opening.clear()
        assertTrue(guard.blocked)
        // En otro encendido, una vez más y ya.
        OpenGuard.boot = { 6 }
        assertFalse(guard.blocked)
        guard.begin()
        OpenGuard.opening.clear()
        OpenGuard.boot = { 7 }
        assertTrue(guard.blocked)
    }

    @Test
    fun anotherLinkOpeningDoesNotUnblockThisOne() {
        guard.begin()
        OpenGuard.opening.clear()
        val other = OpenGuard(prefs, "other")
        other.begin()
        assertTrue(guard.blocked)
        other.end()
    }

    private companion object {
        const val KEY = "topway_opening"
    }
}

/** Preferencias en memoria: solo lo que usan estas pruebas ([OpenGuard], [forgetOtherScreen]). */
internal class MemoryPrefs : SharedPreferences {
    private val map = HashMap<String, Any?>()

    override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
    override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
    override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = defValues
    override fun getAll(): MutableMap<String, *> = map
    override fun contains(key: String) = key in map
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit() = object : SharedPreferences.Editor {
        private fun put(key: String, value: Any?) = apply { map[key] = value }
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?) = put(key, values)
        override fun remove(key: String) = apply { map.remove(key) }
        override fun clear() = apply { map.clear() }
        override fun commit() = true
        override fun apply() = Unit
    }
}
