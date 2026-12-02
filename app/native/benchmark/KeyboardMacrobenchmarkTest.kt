package com.package.name.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeyboardMacrobenchmarkTest {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun keyboardSettingsLaunchAndFrameTiming120HzTarget() {
        benchmarkRule.measureRepeated(
            packageName = "com.package.name",
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            iterations = 3,
            startupMode = StartupMode.WARM,
        ) {
            pressHome()
            startActivityAndWait()
            device.waitForIdle()
        }
    }
}
