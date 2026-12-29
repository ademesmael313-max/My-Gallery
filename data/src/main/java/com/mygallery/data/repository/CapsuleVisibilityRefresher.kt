package com.mygallery.data.repository

import com.mygallery.data.local.MediaDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Re-runs time-based Room queries when a capsule becomes due. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class CapsuleVisibilityRefresher @Inject constructor(
    private val dao: MediaDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            dao.observeCapsuleItems()
                .transformLatest { capsules ->
                    val nextDeadline = capsules.minOfOrNull { it.capsuleUntil }
                        ?: return@transformLatest
                    // A positive delay also covers a clock that is a few milliseconds behind
                    // the deadline when this collector resumes.
                    delay((nextDeadline - System.currentTimeMillis()).coerceAtLeast(1L))
                    emit(Unit)
                }
                .collect {
                    // Room invalidates media_items observers for this no-op update. The stored
                    // capsule value is unchanged; normal queries now include the due row.
                    dao.touchDueCapsules(System.currentTimeMillis())
                }
        }
    }
}
