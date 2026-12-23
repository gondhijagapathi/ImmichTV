package com.jagapathi.immichtv.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates Baseline & Startup Profiles for ImmichTV on a connected Android TV device or emulator:
 *
 * ```
 * ./gradlew :app:generateReleaseBaselineProfile
 * ```
 *
 * Covers cold start (included in the startup DEX layout profile) and TV D-pad journeys across the
 * top navigation bar, timeline scrolling, and sign-in/settings controls.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        val targetPackage = InstrumentationRegistry.getArguments().getString("targetAppId")
            ?: DEFAULT_TARGET_PACKAGE

        // 1. Cold start path -> populates both baseline-prof.txt and startup-prof.txt.
        rule.collect(
            packageName = targetPackage,
            includeInStartupProfile = true
        ) {
            pressHome()
            startActivityAndWait()
            device.waitForIdle()
        }

        // 2. Post-startup TV D-pad navigation journey -> populates baseline-prof.txt.
        rule.collect(
            packageName = targetPackage,
            includeInStartupProfile = false
        ) {
            pressHome()
            startActivityAndWait()
            device.waitForIdle()

            // Exercise horizontal D-pad focus moves across navigation/auth controls and vertical scrolling.
            repeat(3) {
                device.pressDPadRight()
                device.waitForIdle()
            }
            repeat(4) {
                device.pressDPadDown()
                device.waitForIdle()
            }
            repeat(2) {
                device.pressDPadUp()
                device.waitForIdle()
            }
            repeat(2) {
                device.pressDPadLeft()
                device.waitForIdle()
            }
        }
    }

    private companion object {
        const val DEFAULT_TARGET_PACKAGE = "com.jagapathi.immichtv"
    }
}
