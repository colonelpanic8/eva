package com.colonelpanic.eva.devicecontrol.skydive

import com.colonelpanic.eva.devicecontrol.StepTiming
import com.colonelpanic.eva.devicecontrol.TaskPhase
import com.colonelpanic.eva.devicecontrol.TaskProgress
import com.colonelpanic.eva.devicecontrol.TaskResult
import com.colonelpanic.eva.devicecontrol.TaskStatus
import com.colonelpanic.eva.devicecontrol.worker.ReportingTaskAgent
import com.colonelpanic.eva.devicecontrol.worker.WorkerStep
import com.colonelpanic.eva.diagnostics.EvaTrace
import com.colonelpanic.eva.providers.openai.obj
import com.colonelpanic.eva.providers.openai.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * One live session under a single device lease. It stays open for spoken and typed follow-ups until the
 * user, the model or the service ends it. Screen capture runs independently of ordered command delivery.
 */
class SkydiveTaskAgent(
    private val session: SkydiveSession,
    private val nanoTime: () -> Long = System::nanoTime,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis,
) : ReportingTaskAgent {
    private val taskId = UUID.randomUUID().toString()
    private val control = Any()
    private val corrections = Channel<String>(Channel.UNLIMITED)
    private var execution: Job? = null

    @Volatile override var isStopped = false
        private set

    @Volatile override var revision = 0L
        private set
    override val steps = mutableListOf<WorkerStep>()
    override var effects = 0
        private set
    private val inputSummary get() = if (effects == 1) "1 phone input" else "$effects phone inputs"
    private val idle get() = session.microphoneProblem?.let { "Skydive · Watching the screen. $it" } ?: "Skydive · Listening and watching"
    private var uncertain = false
    private val acknowledged = mutableMapOf<String, JsonObject>()
    private val pending = mutableSetOf<String>()
    private var sentRevision = 0L
    private var checking = false
    private var unsupported = 0
    private var serviceLabels = 0
    private var answers = 0
    private var drawings = 0
    private var skippedDrawings = 0
    private var latestReply: String? = null
    private var startNanos = 0L
    private var lastInputNtpMillis = 0L
    private var lastVisibleSince: Long? = null

    @Volatile private var connected = false
    private lateinit var commands: SkydiveCommands
    private lateinit var report: (TaskProgress) -> Unit

    override fun revise(correction: String) {
        require(correction.isNotBlank())
        synchronized(control) {
            if (isStopped) return
            revision++
            corrections.trySend(correction)
        }
    }

    override fun cancel() {
        synchronized(control) {
            isStopped = true
            execution?.cancel()
        }
    }

    override suspend fun run(
        goal: String,
        onProgress: (TaskProgress) -> Unit,
    ): TaskResult =
        supervisorScope {
            val work =
                async(start = CoroutineStart.LAZY) {
                    report = onProgress
                    startNanos = nanoTime()
                    progress(TaskPhase.OBSERVING, "Skydive · Connecting to the phone screen…")
                    commands = SkydiveCommands(session.connect(goal))
                    connected = true
                    progress(TaskPhase.THINKING, idle)
                    coroutineScope {
                        val video =
                            launch {
                                session.stream()
                                throw SkydiveFailure("Skydive stopped receiving screen frames.")
                            }
                        try {
                            var result: TaskResult? = null
                            while (result == null) {
                                result =
                                    select {
                                        corrections.onReceive { correction ->
                                            steer(correction)
                                            null
                                        }
                                        session.events.onReceive { receive(Json.parseToJsonElement(it).jsonObject) }
                                    }
                            }
                            result
                        } finally {
                            video.cancel()
                        }
                    }
                }
            synchronized(control) {
                check(execution == null)
                execution = work
                if (isStopped) work.cancel()
            }
            try {
                work.await()
            } catch (error: CancellationException) {
                currentCoroutineContext().ensureActive()
                when {
                    !isStopped -> failure("The Skydive connection timed out.")
                    connected -> result(TaskStatus.COMPLETED, "The Skydive session ended after $inputSummary.")
                    else -> result(TaskStatus.CANCELLED, "Stopped Skydive.")
                }
            } catch (_: SkydiveDisconnected) {
                disconnected()
            } catch (_: ClosedReceiveChannelException) {
                disconnected()
            } catch (error: SkydiveFailure) {
                failure(checkNotNull(error.message))
            } catch (_: Exception) {
                failure("The Skydive screen connection failed. Check the network and screen control setup.")
            } finally {
                corrections.close()
                withContext(NonCancellable) {
                    work.cancelAndJoin()
                    EvaTrace.info(
                        "skydive.session",
                        "labels" to serviceLabels,
                        "answers" to answers,
                        "drawings" to drawings,
                        "skippedDrawings" to skippedDrawings,
                        "inputs" to effects,
                    )
                    session.close()
                }
            }
        }

    private fun result(
        status: TaskStatus,
        summary: String,
    ) = if (uncertain) {
        TaskResult(
            taskId,
            revision,
            TaskStatus.UNKNOWN,
            "Skydive lost the result of a phone input. Check the screen before retrying.",
            steps.size,
        )
    } else if (status == TaskStatus.COMPLETED && effects == 0 && answers == 0 && serviceLabels == 0 && drawings == 0) {
        val detail =
            session.streamProblem?.let { "$it." } ?: if (skippedDrawings > 0) "No drawings could be shown." else "No reply received."
        TaskResult(taskId, revision, status, "$summary $detail", steps.size)
    } else {
        TaskResult(taskId, revision, status, summary, steps.size)
    }

    private fun failure(reason: String) =
        result(
            TaskStatus.FAILED,
            if (effects > 0) "$reason Earlier inputs ($effects) may have changed the phone." else reason,
        )

    /** The service ends idle and expired sessions itself. Only a dropped connection or an error reason is a failure. */
    private fun disconnected(event: JsonObject? = null): TaskResult {
        val reason = event?.code("reason")
        return when {
            event == null -> failure("Skydive disconnected.")
            reason?.endsWith("_error") == true -> failure("Skydive closed the session ($reason).")
            else -> result(TaskStatus.COMPLETED, "Skydive closed the session${reason?.let { " ($it)" }.orEmpty()} after $inputSummary.")
        }
    }

    /** Service identifiers only. Free text from the service stays out of receipts. */
    private fun JsonObject.code(vararg keys: String): String? {
        val source = obj("error") ?: this
        return keys.firstNotNullOfOrNull { key -> source.str(key)?.takeIf { it != "error" && CODE.matches(it) } }
    }

    private fun progress(
        phase: TaskPhase,
        message: String,
    ) = report(TaskProgress(taskId, revision, steps.size, phase, message, screenReply = latestReply))

    private fun send(
        type: String,
        fields: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ): String {
        val eventId = "evt_" + UUID.randomUUID().toString().replace("-", "")
        val event =
            buildJsonObject {
                put("event_id", eventId)
                put("type", type)
                fields()
            }.toString()
        if (event.toByteArray().size > 65536) throw SkydiveFailure("The Skydive message exceeded its 64 KiB protocol limit.")
        if (!session.send(event)) throw SkydiveDisconnected()
        return eventId
    }

    private fun steer(text: String) {
        commands.discardDrag()
        pending +=
            send("input.text.append") {
                put("text", text)
                put("source", "typed")
                put("submission_id", UUID.randomUUID().toString())
            }
        sentRevision++
        progress(TaskPhase.THINKING, "Skydive · Sending your message…")
    }

    private suspend fun receive(event: JsonObject): TaskResult? {
        when (event.str("type")) {
            "input.accepted" -> {
                if (pending.remove(event.str("client_event_id")) && pending.isEmpty()) {
                    progress(TaskPhase.THINKING, "Skydive · Message received")
                }
            }

            "computer.safety.started" -> {
                checking = true
                progress(TaskPhase.THINKING, "Skydive · Checking the action…")
            }

            "computer.safety.finished" -> {
                if (event.str("outcome") == "blocked") {
                    val reason = "Skydive stopped. OpenAI blocked an action."
                    session.showStopReason(reason)
                    return failure(reason)
                }
                checking = false
            }

            "computer.commands" -> {
                return batch(event["updates"] as? JsonArray ?: return failure("Skydive sent an invalid command batch."))
            }

            "annotations.clear" -> {
                session.draw(commands.clearInk().ink)
            }

            "computer.label.updated" -> {
                val text = event.displayText() ?: event.obj("label")?.displayText()
                if (text != null) serviceLabels++
                if (session.overlayProblem == null) session.showLabel(text)
                if (answers == 0 && text != null) latestReply = text
                spoken(text)
            }

            "error" -> {
                val code = event.code("code", "type", "reason")
                return failure("Skydive reported a session error${code?.let { " ($it)" }.orEmpty()}.")
            }

            "session.closed" -> {
                return disconnected(event)
            }
        }
        return null
    }

    private suspend fun batch(updates: JsonArray): TaskResult? {
        val results = mutableListOf<JsonObject>()
        var terminal: TaskResult? = null
        // A move and its click (or a sequence of keystrokes) often share one captured frame.
        val precedingBatch = lastInputNtpMillis
        val previousEffects = effects
        val fresh = session.frameAfterInput
        // Later commands in a batch assume the earlier ones ran, such as typing after a tap that focuses a field.
        var broken = false
        for (update in updates) {
            currentCoroutineContext().ensureActive()
            val item = update.jsonObject
            if (item.str("op") != "ready") continue
            val id = item.str("command_id")?.takeIf(String::isNotBlank) ?: return failure("Skydive sent a command without an ID.")
            val previous = acknowledged[id]
            if (previous != null) {
                results += previous
                if (previous.str("status") != "succeeded") broken = true
                continue
            }
            val command = item.obj("command") ?: return failure("Skydive sent a command without a body.")
            val capture = (item["input_video_capture_ntp_ms"] as? JsonPrimitive)?.longOrNull ?: 0
            val visibleSince = session.visibleSinceMillis
            if (lastVisibleSince != visibleSince) {
                commands.discardDrag()
                lastVisibleSince = visibleSince
            }
            val stale = visibleSince == null || (capture > 0 && capture < maxOf(precedingBatch, visibleSince + NTP_EPOCH_MILLIS))
            var output: String? = null
            var succeeded = false
            val type = command.str("type").orEmpty()
            val needsFrame = type in POINTER_COMMANDS
            val ready = !needsFrame || (fresh && previousEffects == effects)
            // A refused gesture must not swallow the model's explanation in the same batch.
            val drawing = type.isSkydiveDrawing()
            val current =
                if (drawing) {
                    visibleSince != null || command.displayText() != null || session.overlayProblem == null
                } else {
                    !broken && ready && !stale
                }
            if (current && !checking && pending.isEmpty() && sentRevision == revision) {
                try {
                    val action = commands.parse(command)
                    succeeded = true
                    when (action) {
                        is ScreenCommand.Draw -> {
                            deliver(action.ink)
                        }

                        is ScreenCommand.Input -> {
                            session.moveCursor(commands.x, commands.y)
                            repeat(action.count) {
                                if (succeeded) succeeded = perform(action, id, type)
                            }
                        }

                        is ScreenCommand.Wait -> {
                            val correction = withTimeoutOrNull(action.millis) { corrections.receive() }
                            if (correction != null) {
                                steer(correction)
                                succeeded = false
                            }
                        }

                        ScreenCommand.Move -> {
                            session.moveCursor(commands.x, commands.y)
                        }

                        ScreenCommand.Inspect -> {
                            output = "Android (${commands.x}, ${commands.y})"
                        }

                        ScreenCommand.Finished -> {
                            commands.releaseModifiers()
                            commands.discardDrag()
                        }

                        ScreenCommand.Hangup -> {
                            terminal = result(TaskStatus.COMPLETED, "Skydive ended the session after $inputSummary.")
                        }
                    }
                } catch (error: SkydiveFailure) {
                    succeeded = false
                    terminal = failure(checkNotNull(error.message))
                } catch (error: IllegalArgumentException) {
                    // The service learns from the failed receipt and can try another way.
                    succeeded = false
                    commands.discardDrag()
                    val kind = type.removePrefix("computer.").takeIf(CODE::matches) ?: "unrecognized"
                    val skipped = "Skipped $kind" + (error as? SkydiveRejected)?.let { ": ${it.reason}" }.orEmpty()
                    if (drawing) {
                        skippedDrawings++
                        EvaTrace.info("skydive.draw_failed", "kind" to kind, "reason" to (error as? SkydiveRejected)?.reason)
                    }
                    steps += WorkerStep(steps.size + 1, sentRevision, kind, "unsupported", StepTiming(), id, detail = skipped)
                    if (++unsupported >= UNSUPPORTED_LIMIT) {
                        terminal = failure("Skydive sent $UNSUPPORTED_LIMIT inputs in a row that this phone cannot perform.")
                    } else if (!drawing || command.displayText() == null) {
                        progress(TaskPhase.PROGRESS, "Skydive · $skipped")
                    }
                }
                if (succeeded) unsupported = 0
            } else {
                commands.discardDrag()
                if (drawing) skippedDrawings++
            }
            if (!succeeded) broken = true
            val receipt =
                buildJsonObject {
                    put("command_id", id)
                    put("status", if (succeeded) "succeeded" else "failed")
                    put("timestamp", (nanoTime() - startNanos) / 1000)
                    if (succeeded) {
                        output?.let { put("output", it) }
                    } else {
                        put("code", "execution_failed")
                    }
                }
            acknowledged[id] = receipt
            results += receipt
            if (terminal != null) break
        }
        if (results.isNotEmpty()) {
            send("computer.command.results") {
                put("results", JsonArray(results))
                put("held_modifiers", JsonArray(commands.heldModifiers.map(::JsonPrimitive)))
            }
        }
        return terminal
    }

    private suspend fun deliver(ink: SkydiveInk) {
        val mark = ink as? SkydiveInk.Mark
        mark?.label?.let {
            answers++
            latestReply = it
            spoken(it)
        }
        if (mark != null) {
            session.overlayProblem?.let {
                // The in-app answer is complete even without an overlay. A stroke still needs one.
                if (mark.label != null) return
                throw SkydiveRejected(it)
            }
        }
        session.draw(ink)?.let { throw SkydiveRejected(it) }
        if (mark != null) drawings++
    }

    private suspend fun perform(
        action: ScreenCommand.Input,
        id: String,
        type: String,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        val rev = sentRevision
        progress(TaskPhase.ACTING, "Skydive · ${action.detail}")
        val before = nanoTime()
        var status = "outcome_unknown"
        try {
            // Finish the one in-flight exchange before releasing the lease, even on Stop.
            withContext(NonCancellable) {
                if (isStopped || rev != revision || session.visibleSinceMillis == null) {
                    status = "not_dispatched"
                    return@withContext
                }
                uncertain = true
                session.perform(action.command)
                uncertain = false
                lastInputNtpMillis = currentTimeMillis() + NTP_EPOCH_MILLIS
                effects++
                status = "ok"
            }
            return status == "ok"
        } catch (error: SkydiveFailure) {
            uncertain = false
            status = "not_dispatched"
            throw error
        } finally {
            steps +=
                WorkerStep(
                    steps.size + 1,
                    rev,
                    type.removePrefix("computer."),
                    status,
                    StepTiming(actionMillis = (nanoTime() - before) / 1_000_000),
                    callId = id,
                    detail = action.detail,
                    backend = session.backend,
                )
            progress(TaskPhase.PROGRESS, idle)
        }
    }

    /** Shown while the session runs. The service's words never enter the receipt. */
    private fun spoken(text: String?) {
        val line = text?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return
        progress(TaskPhase.PROGRESS, "Skydive · " + if (line.length > SPOKEN_LIMIT) line.take(SPOKEN_LIMIT - 1) + "…" else line)
    }

    private companion object {
        const val NTP_EPOCH_MILLIS = 2_208_988_800_000L
        const val UNSUPPORTED_LIMIT = 20
        const val SPOKEN_LIMIT = 160
        val POINTER_COMMANDS = setOf("computer.click", "computer.scroll", "computer.drag", "computer.release")
        val CODE = Regex("[A-Za-z0-9_.:-]{1,64}")
    }
}
