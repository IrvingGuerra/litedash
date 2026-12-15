package com.acloud.newinterface

import android.os.Parcel
import android.os.Parcelable

/**
 * La canción del reproductor de fábrica de las NWD (`com.nwd.android.music.ui`): la mete en los extras de su
 * `com.android.music.metachanged`, y sin una clase con este nombre Android no puede leer NINGÚN extra de ese aviso
 * (en Android ≤ 12 el bundle se lee entero), así que su título y artista se perdían. Basta con poder leerla: los
 * campos van en el mismo orden que los escribe la de fábrica (13: 8 textos, un número y 4 textos).
 * El nombre y el paquete no se pueden cambiar (R8 los conserva: `proguard-rules.pro`).
 */
class MusicBean private constructor(parcel: Parcel) : Parcelable {
    private val head = Array(8) { parcel.readString() }
    private val type = parcel.readInt()
    private val tail = Array(4) { parcel.readString() }

    /** El título (TITLE) y el artista (ARTIST), por si el aviso no los trae sueltos. */
    val title: String? get() = head[6]
    val artist: String? get() = head[3]

    override fun writeToParcel(dest: Parcel, flags: Int) {
        head.forEach(dest::writeString)
        dest.writeInt(type)
        tail.forEach(dest::writeString)
    }

    override fun describeContents() = 0

    companion object {
        /** El reproductor de fábrica que la manda. */
        const val PLAYER = "com.nwd.android.music.ui"

        @JvmField
        val CREATOR = object : Parcelable.Creator<MusicBean> {
            override fun createFromParcel(source: Parcel) = MusicBean(source)
            override fun newArray(size: Int) = arrayOfNulls<MusicBean>(size)
        }
    }
}
