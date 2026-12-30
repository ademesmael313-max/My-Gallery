package com.mygallery.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TARGET_PACKAGE = "com.mygallery"

@RunWith(AndroidJUnit4::class)
@LargeTest
class GalleryScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun scrollGallery() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        startupMode = StartupMode.WARM,
        iterations = 5,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            device.waitForIdle()
            // Fail explicitly instead of reporting a meaningless empty-screen scroll.
            check(device.findObject(By.res("gallery_list")) != null) {
                "A populated test gallery is required for the scrolling benchmark."
            }
        },
    ) {
        val gallery = device.findObject(By.res("gallery_list"))
        check(gallery != null) { "The gallery list is not visible." }
        gallery.setGestureMargin(device.displayWidth / 5)
        repeat(3) {
            gallery.fling(Direction.DOWN)
            device.waitForIdle()
        }
    }
}
