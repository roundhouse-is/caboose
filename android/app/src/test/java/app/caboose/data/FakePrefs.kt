package app.caboose.data

import android.content.SharedPreferences

/** Preferences in memory. [disk] is what another start would read, and [states] is every state it was ever in. */
class FakePrefs(var disk: Map<String, Any?> = emptyMap()) : SharedPreferences {
    val states = mutableListOf(disk)
    /** Makes the next write die before it reaches the disk. */
    var crash = false

    override fun getAll(): MutableMap<String, *> = disk.toMutableMap()
    override fun getString(k: String, d: String?) = disk[k] as String? ?: d
    @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: MutableSet<String>?) = (disk[k] as Set<String>?)?.toMutableSet() ?: d
    override fun getInt(k: String, d: Int) = disk[k] as Int? ?: d
    override fun getLong(k: String, d: Long) = disk[k] as Long? ?: d
    override fun getFloat(k: String, d: Float) = disk[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean) = disk[k] as Boolean? ?: d
    override fun contains(k: String) = k in disk
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit() = object : SharedPreferences.Editor {
        val next = disk.toMutableMap()
        private fun set(k: String, v: Any?) = apply { next[k] = v }
        override fun putString(k: String, v: String?) = set(k, v)
        override fun putStringSet(k: String, v: MutableSet<String>?) = set(k, v)
        override fun putInt(k: String, v: Int) = set(k, v)
        override fun putLong(k: String, v: Long) = set(k, v)
        override fun putFloat(k: String, v: Float) = set(k, v)
        override fun putBoolean(k: String, v: Boolean) = set(k, v)
        override fun remove(k: String) = apply { next.remove(k) }
        override fun clear() = apply { next.clear() }
        override fun commit(): Boolean { if (crash) error("the process died"); disk = next.toMap(); states += disk; return true }
        override fun apply() { commit() }
    }
}

/** Settings with one server, as most people have. */
fun one(url: String = "", key: String = "", chatModel: String = "auto") = Settings().at(url, key).choose(ModelJob.Chat, chatModel)
