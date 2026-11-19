package com.example.robotjcontrolerfixedcamera_as.domain.model

import kotlin.random.Random

/**
 * Discrete onboard LED color presets supported by the physical Apitor Robot J BLE protocol
 * (`0x55 0xAA 0x04 <index> <color> 0x00 0x00`).
 */
enum class LedColor(val protocolCode: Byte) {
    OFF(0x00),
    RED(0x01),
    ORANGE(0x02),
    YELLOW(0x03),
    GREEN(0x04),
    CYAN(0x05),
    BLUE(0x06),
    PURPLE(0x07),
    WHITE(0x0A);

    companion object {
        /** All visible (lit, non-off) LED colors eligible for periodic keep-alive heartbeats. */
        val VISIBLE_COLORS: List<LedColor> = entries.filter { it != OFF }

        /**
         * Picks a uniformly random visible [LedColor] excluding [OFF], and excluding [previousColor]
         * when provided so consecutive keep-alive heartbeats never repeat back-to-back.
         */
        fun pickNextRandomVisibleColor(
            previousColor: LedColor? = null,
            random: Random = Random.Default
        ): LedColor {
            val candidates = if (previousColor != null) {
                VISIBLE_COLORS.filter { it != previousColor }
            } else {
                VISIBLE_COLORS
            }
            return candidates[random.nextInt(candidates.size)]
        }
    }
}
