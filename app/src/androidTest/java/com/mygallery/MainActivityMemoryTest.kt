package com.mygallery

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import leakcanary.Clock
import leakcanary.ObjectWatcher
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executor

@RunWith(AndroidJUnit4::class)
class MainActivityMemoryTest {
    @Test
    fun destroyedMainActivityIsNotRetained() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val pendingChecks = mutableListOf<Runnable>()
        val watcher = ObjectWatcher(
            clock = Clock { SystemClock.uptimeMillis() },
            // Hold the check until the scenario has closed and GC has had a chance to run.
            checkRetainedExecutor = Executor { pendingChecks += it },
        )
        var activity: MainActivity? = null
        scenario.onActivity { activity = it }
        watcher.watch(requireNotNull(activity), "MainActivity received ActivityScenario.close()")
        activity = null
        scenario.close()

        repeat(3) {
            System.gc()
            Thread.sleep(100)
        }
        pendingChecks.forEach { it.run() }

        // Inspect only after the queued check; ObjectWatcher has no hasRetainedObjects property.
        assertTrue("MainActivity was retained after its scenario closed", watcher.retainedObjects.isEmpty())
    }
}
