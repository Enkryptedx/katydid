package com.katydid.app

import android.content.Context

/**
 * Release no-op twin of the debug [DebugVoiceReady].
 *
 * [AVAILABLE] is false here and [forced] always returns false, touching no
 * file. A release build cannot be talked into reporting a voice it does not
 * have: the override is not merely switched off, it is a different source file
 * with no logic in it. See the debug variant for the full reasoning.
 */
object DebugVoiceReady {

    const val AVAILABLE = false

    /** Always false. Nothing is read; no marker file is consulted. */
    @Suppress("UNUSED_PARAMETER")
    fun forced(context: Context): Boolean = false
}
