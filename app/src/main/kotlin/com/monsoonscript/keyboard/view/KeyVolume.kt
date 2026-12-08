package com.monsoonscript.keyboard.view

/**
 * The volume of the key click (L22, D129): the setting is a percentage from [MIN] to [MAX] and the click is played with [gain]. The slider is scaled like a volume knob
 * (the loudness we hear grows roughly with the square of the amplitude), so half way on the slider sounds about half as loud. At [MAX] nothing changes from before the
 * setting existed. Pure, so it can be tested.
 */
object KeyVolume {
    const val MIN = 10
    const val MAX = 100

    fun clamp(percent: Int): Int = percent.coerceIn(MIN, MAX)

    /** True at the top of the slider: Android's click is then played the old way, at its own volume. */
    fun isFull(percent: Int): Boolean = clamp(percent) >= MAX

    /** The amplitude to play with, 0.01 .. 1.0. */
    fun gain(percent: Int): Float {
        val f = clamp(percent) / 100f
        return f * f
    }
}
