package com.katydid.app

/**
 * Release build: the test-tracker injector does not exist.
 *
 * This is the whole point of the `src/debug` / `src/release` split. The debug
 * variant compiles a sibling file that can fabricate tracker sightings and
 * write them into the user's encrypted log. That file is **not in this source
 * set**, so it is not compiled, not optimised away, not stripped — simply
 * never present. Auditing a release APK will not find it.
 *
 * The previous arrangement guarded the same code with `BuildConfig.DEBUG`.
 * That is a compile-time constant and R8 does eliminate the branch, so it was
 * very probably fine — but it rested on a flag staying correct and on
 * minification staying enabled. For a capability whose entire job is to write
 * **fabricated evidence** into a log the user may one day hand to a lawyer or
 * the police, "very probably fine" is the wrong standard. Absence is better
 * than a guard.
 *
 * [AVAILABLE] is false here, so the control never renders either: the button
 * and the behaviour are governed by one switch and cannot drift apart.
 */
object DebugTestTracker {

    const val AVAILABLE = false

    /** No-op. Present only so shared UI code compiles against both variants. */
    @Suppress("UNUSED_PARAMETER")
    fun inject(engine: FollowMeEngine) = Unit
}
