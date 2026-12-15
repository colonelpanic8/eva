package com.colonelpanic.eva.devicecontrol.worker

import com.colonelpanic.eva.devicecontrol.StepTiming
import com.colonelpanic.eva.devicecontrol.TaskAgent

interface ReportingTaskAgent : TaskAgent {
    val revision: Long
    val isStopped: Boolean
    val steps: List<WorkerStep>
    val effects: Int
}

data class WorkerStep(
    val step: Int,
    val revision: Long,
    val kind: String,
    val result: String,
    val timing: StepTiming,
    val callId: String? = null,
    val responseId: String? = null,
    val outputItemId: String? = null,
    /** The call in words, with password text redacted and secrets named only by label. */
    val detail: String = kind,
    /** Why the worker said it made the call. */
    val intent: String? = null,
    /** The backend serving the task when the step ran, once one has read the screen. */
    val backend: String? = null,
)
