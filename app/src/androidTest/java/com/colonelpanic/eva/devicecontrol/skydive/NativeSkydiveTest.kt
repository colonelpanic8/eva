package com.colonelpanic.eva.devicecontrol.skydive

import android.app.Notification
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.colonelpanic.eva.EvaApplication
import com.colonelpanic.eva.MainActivity
import com.colonelpanic.eva.audio.MicrophonePermission
import com.colonelpanic.eva.audio.webrtc.WebRtcMediaSessionFactory
import com.colonelpanic.eva.capability.InvocationStatus
import com.colonelpanic.eva.conversation.TaskState
import com.colonelpanic.eva.conversation.TurnStatus
import com.colonelpanic.eva.conversation.prompt.Wording
import com.colonelpanic.eva.devicecontrol.ShizukuPortalTransport
import com.colonelpanic.eva.devicecontrol.TaskResult
import com.colonelpanic.eva.devicecontrol.TaskStatus
import com.colonelpanic.eva.devicecontrol.portal.PortalBackend
import com.colonelpanic.eva.devicecontrol.portal.PortalClient
import com.colonelpanic.eva.devicecontrol.portal.PortalCommand
import com.colonelpanic.eva.devicecontrol.portal.PortalTransport
import com.colonelpanic.eva.providers.loadSubscriptionTokens
import com.colonelpanic.eva.providers.openai.ChatGptTokens
import com.colonelpanic.eva.providers.openai.SkydiveSignaling
import com.colonelpanic.eva.providers.subscriptionAccess
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Screen capture and real input are confined to the separately opted-in emulator fixture. */
@RunWith(AndroidJUnit4::class)
class NativeSkydiveTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as EvaApplication
    private val sandbox = Sandbox()
    private val backgroundSince = MutableStateFlow<Long?>(0L)

    private fun session(signaler: SkydiveSignaler) =
        AndroidSkydiveSession(
            app,
            WebRtcMediaSessionFactory(app),
            signaler,
            listOf(ScreenRoute("sandbox", sandbox, capture = { sandbox.frame() })),
            backgroundSince = backgroundSince,
            unavailable = { null },
        )

    /** A live session ends when its user does, so a test ends it once the screen shows the result. */
    private suspend fun SkydiveTaskAgent.runUntil(
        goal: String,
        shown: suspend () -> Boolean,
    ): TaskResult =
        coroutineScope {
            val result = async { run(goal) {} }
            while (!result.isCompleted && !shown()) delay(50)
            cancel()
            result.await()
        }

    @Test
    fun androidOfferHasSilentAudioSendOnlyAvcAndData() {
        var offer = ""
        val agent =
            SkydiveTaskAgent(
                session { sdp, _, _ ->
                    offer = sdp
                    throw SkydiveFailure("Offline offer check.")
                },
            )
        val result = runBlocking { withTimeout(30_000) { agent.run("Offline") {} } }
        assertEquals("Offline offer check.", result.summary)
        val audio = offer.substringAfter("m=audio ").substringBefore("m=video ")
        val video = offer.substringAfter("m=video ").substringBefore("m=application ")
        assertTrue(audio.contains("opus/48000/2", ignoreCase = true) && "a=sendrecv" in audio)
        assertTrue("a=sendonly" in video && "H264/90000" in video && "packetization-mode=1" in video && "rtx/90000" in video)
        assertTrue("webrtc-datachannel" in offer)
        assertEquals(0, sandbox.taps.size)
    }

    @Test
    fun liveSkydiveFindsTwoSuccessiveTargetsOnSyntheticPhone() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicit live subscription test only", args.getString("evaLiveSkydive") == "true")
        val signaling = SkydiveSignaling(subscriptionAccess(args, app), Wording.bundled, "low")
        val connection = session(signaling)
        val start = SystemClock.elapsedRealtime()
        val result =
            runBlocking {
                withTimeout(90_000) {
                    SkydiveTaskAgent(connection).runUntil("Tap the blue button shown at each step until the screen says ALL DONE.") {
                        sandbox.step == 2
                    }
                }
            }
        val times = sandbox.taps.map { it - start }
        instrumentation.sendStatus(
            0,
            Bundle().apply {
                putString(
                    "skydive",
                    "Reached ${sandbox.step} targets, taps at $times ms. Total ${SystemClock.elapsedRealtime() - start} ms. ${result.summary}",
                )
            },
        )
        assertEquals(result.summary, 2, sandbox.step)
        assertEquals(2, sandbox.taps.size)
        assertEquals(result.summary, TaskStatus.COMPLETED, result.status)
    }

    @Test
    fun liveCorrectionChangesTheSecondTargetAfterPausing() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicit live subscription test only", args.getString("evaLiveSkydive") == "true")
        val signaling = SkydiveSignaling(subscriptionAccess(args, app), Wording.bundled, "low")
        val agent = SkydiveTaskAgent(session(signaling))
        val start = SystemClock.elapsedRealtime()
        val result =
            runBlocking {
                withTimeout(45_000) {
                    sandbox.onFirstTap = {
                        backgroundSince.value = null
                        launch {
                            delay(200)
                            val paused = sandbox.frames
                            delay(500)
                            assertEquals(paused, sandbox.frames)
                            agent.revise("Correction for step 2. Tap Orange instead of Blue. Finish when you see ALL DONE.")
                            backgroundSince.value = System.currentTimeMillis()
                        }
                    }
                    agent.runUntil("Tap Blue on both steps until the screen says ALL DONE.") { sandbox.step == 2 }
                }
            }
        val times = sandbox.taps.map { it - start }
        instrumentation.sendStatus(
            0,
            Bundle().apply {
                putString(
                    "skydive",
                    "Revised after step 1. Taps at $times ms, ended after ${SystemClock.elapsedRealtime() - start} ms. ${result.summary}",
                )
            },
        )
        assertEquals(result.summary, 2, sandbox.step)
        assertEquals(listOf(0L, 1L), agent.steps.map { it.revision })
        assertEquals(TaskStatus.COMPLETED, result.status)
    }

    @Test
    fun stopFromNotificationCancelsBeforeSharingOnDedicatedEmulator() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("evaSkydiveFixture") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone") || Build.FINGERPRINT.contains("emulator"))
        val lease = app.deviceTasks.lease
        val notifications = app.getSystemService(NotificationManager::class.java)
        check(notifications.areNotificationsEnabled()) { "Enable EVA Debug notifications on the test emulator." }
        val emptyAccount = ChatGptTokens("", "", "", null, null, null, 0)
        check(!app.chatGpt.signedIn || runBlocking { app.chatGpt.current() == emptyAccount }) {
            "Use a signed-out test emulator. This UI test installs a temporary empty account."
        }
        val configurator = Configurator.getInstance()
        val automationFlags = configurator.uiAutomationFlags
        configurator.setUiAutomationFlags(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val device = UiDevice.getInstance(instrumentation)
        val controller = app.controller
        val originalToken = app.capabilities.portalToken()
        val originalSettings = app.capabilities.deviceTask
        runBlocking { lease.acquire("test-holder") }
        try {
            // The lease blocks capture. The composer still requires one configured route.
            if (originalToken == null && "portal" in app.capabilities.deviceTask.backends) {
                app.capabilities.savePortalToken(portalToken())
            }
            app.capabilities.saveDeviceTask(originalSettings.copy(skydiveVoice = true))
            app.chatGpt.save(emptyAccount)
            ActivityScenario.launch(MainActivity::class.java).use {
                runBlocking {
                    withTimeout(30_000) {
                        checkNotNull(device.wait(Until.findObject(By.text("Skydive")), 10_000)).click()
                        check(device.wait(Until.hasObject(By.text("Start listening")), 5_000))
                        checkNotNull(device.wait(Until.findObject(By.text("Live microphone")), 5_000)).click()
                        check(device.wait(Until.gone(By.text("Start listening")), 5_000))
                        assertEquals(originalSettings.copy(skydiveVoice = false), app.capabilities.deviceTask)
                        check(controller.taskSnapshots.value.isEmpty())
                        val sample = "Open the Clock app"
                        checkNotNull(device.wait(Until.findObject(By.text(sample)), 5_000)).click()
                        checkNotNull(device.wait(Until.findObject(By.desc("Screen control settings")), 5_000)).click()
                        check(device.wait(Until.hasObject(By.text("Settings")), 8_000))
                        device.pressBack()
                        checkNotNull(device.wait(Until.findObject(By.desc("Send").enabled(true)), 5_000)).click()
                        val task =
                            controller.taskSnapshots
                                .first { tasks ->
                                    tasks.any { it.state == TaskState.WAITING_FOR_DEVICE }
                                }.single()
                        assertEquals(sample, task.request)
                        app.backgroundSince.first { it != null }

                        fun stop() =
                            notifications.activeNotifications.firstNotNullOfOrNull { notification ->
                                notification.notification.actions?.firstOrNull { it.title.toString() == "End Skydive" }
                            }
                        while (stop() == null) delay(50)
                        checkNotNull(stop()).actionIntent.send()
                        controller.taskSnapshots.first { it.isEmpty() }
                        assertEquals("test-holder", lease.owner)
                        assertEquals(
                            TurnStatus.INTERRUPTED,
                            app.conversations
                                .turns(task.threadId)
                                .first { it.id == task.taskId }
                                .status,
                        )
                        assertEquals(
                            InvocationStatus.NOT_EXECUTED,
                            app.invocations
                                .history()
                                .first { it.turnId == task.taskId }
                                .status,
                        )
                    }
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                controller.state.value.skydiveTurnId
                    ?.let(controller::stopTask)
            }
            app.chatGpt.clear()
            app.capabilities.saveDeviceTask(originalSettings)
            if (originalToken == null) app.capabilities.savePortalToken("")
            configurator.setUiAutomationFlags(automationFlags)
            // Instrumentation may kill the process before the account store's asynchronous removal reaches disk.
            app.getSharedPreferences("eva.secrets", Context.MODE_PRIVATE).edit(commit = true) {}
            lease.release("test-holder")
        }
    }

    @Test
    fun liveShizukuCounterOnDedicatedEmulator() = liveFixture("shizuku")

    @Test
    fun liveInkAndTouchThroughOnDedicatedEmulator() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("evaLiveSkydive") == "true" && args.getString("evaSkydiveFixture") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone"))
        check(skydiveInkAvailable(app)) { "Grant EVA Debug display-over-other-apps permission on the test emulator." }
        val token = portalToken()
        val portal = PortalClient(token = { token })
        val inspector = PortalBackend(portal, backend = "portal")
        val drawing = Channel<SkydiveInk.Mark>(Channel.UNLIMITED)
        val noInput =
            object : PortalTransport by portal {
                override suspend fun command(command: PortalCommand) = error("The annotation demo requests no phone inputs.")
            }
        val signaling = SkydiveSignaling(subscriptionAccess(args, app), Wording.bundled, "low", replies = SkydiveSignaling.Replies.OVERLAY)
        val android = AndroidSkydiveSession(app, WebRtcMediaSessionFactory(app), signaling, listOf(ScreenRoute("portal", noInput))) { null }
        val screen =
            object : SkydiveSession by android {
                override suspend fun draw(ink: SkydiveInk): String? =
                    android.draw(ink).also { problem ->
                        if (problem == null && ink is SkydiveInk.Mark) drawing.trySend(ink)
                    }
            }
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val agent = SkydiveTaskAgent(screen)
        runBlocking {
            withTimeout(55_000) {
                val startScreen = inspector.observe()
                check(startScreen.packageName == "com.colonelpanic.eva.devicefixture")
                check(startScreen.elements.any { it.text == "Count: 0" })
                val button = startScreen.elements.first { it.contentDescription == "probe-increment" }.bounds
                val result =
                    async {
                        agent.run(
                            "Draw a cyan outline around the Increment counter button and label it TAP HERE with a text1 annotation. " +
                                "Do not tap or change the app. Stay connected and leave the ink visible until I reply.",
                        ) {}
                    }
                try {
                    var outlined = false
                    var labeled = false
                    while (!outlined || !labeled) {
                        val mark = drawing.receive()
                        outlined = outlined || mark.points.size >= 3
                        labeled = labeled || mark.label?.contains("TAP HERE", ignoreCase = true) == true
                    }
                    delay(2_000)
                    assertTrue(inspector.observe().elements.any { it.text == "Count: 0" })
                    val x = (button.left + button.right) / 2
                    val y = (button.top + button.bottom) / 2
                    ParcelFileDescriptor
                        .AutoCloseInputStream(
                            automation.executeShellCommand("input tap $x $y"),
                        ).use { check(it.readBytes().isEmpty()) }
                    withTimeout(4_000) {
                        while (inspector.observe().elements.none { it.text == "Count: 1" }) delay(80)
                    }
                    instrumentation.sendStatus(
                        0,
                        Bundle().apply { putString("skydive", "Live outline and label rendered. Tap passed through.") },
                    )
                    delay(2_000)
                    agent.revise(
                        "Clear your old ink, then outline the Count: 1 text in cyan and add a text1 label COUNT IS 1. " +
                            "Leave it visible until I stop. Do not touch the app.",
                    )
                    while (drawing.receive().label?.contains("COUNT IS 1", ignoreCase = true) != true) {
                        // Wait for the new annotation before ending the recording.
                    }
                    delay(3_000)
                    assertTrue("The session ended by itself.", result.isActive)
                } finally {
                    agent.cancel()
                    val ended = result.await()
                    instrumentation.sendStatus(
                        0,
                        Bundle().apply { putString("skydive", "${ended.summary} Refused: ${agent.steps.map { it.detail }}") },
                    )
                }
            }
        }
    }

    @Test
    fun liveQuestionIsAnsweredOnScreenAndTheSessionTakesAFollowUp() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("evaLiveSkydive") == "true" && args.getString("evaSkydiveFixture") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone"))
        check(skydiveInkAvailable(app)) { "Grant EVA Debug display-over-other-apps permission on the test emulator." }
        val token = portalToken()
        val portal = PortalClient(token = { token })
        val inspector = PortalBackend(portal, backend = "portal")
        val replies = Channel<String>(Channel.UNLIMITED)
        val signaling = SkydiveSignaling(subscriptionAccess(args, app), Wording.bundled, "low", replies = SkydiveSignaling.Replies.OVERLAY)
        val android = AndroidSkydiveSession(app, WebRtcMediaSessionFactory(app), signaling, listOf(ScreenRoute("portal", portal))) { null }
        val screen =
            object : SkydiveSession by android {
                override suspend fun draw(ink: SkydiveInk): String? =
                    android.draw(ink).also { problem ->
                        if (problem == null) (ink as? SkydiveInk.Mark)?.label?.let(replies::trySend)
                    }
            }
        val agent = SkydiveTaskAgent(screen)
        runBlocking {
            withTimeout(80_000) {
                check(inspector.observe().elements.any { it.text == "Count: 0" }) { "Reset the fixture before testing." }
                val result = async { agent.run("What number is the counter on this screen showing?") {} }
                try {
                    val first = replies.receive()
                    delay(4_000)
                    assertTrue("The session ended by itself.", result.isActive)
                    agent.revise("Tap Increment counter once, then tell me the new number.")
                    var second = replies.receive()
                    while (inspector.observe().elements.none { it.text == "Count: 1" } || "1" !in second) second = replies.receive()
                    delay(3_000)
                    assertTrue("The session ended by itself.", result.isActive)
                    instrumentation.sendStatus(0, Bundle().apply { putString("skydive", "Replies: [$first] then [$second]") })
                } finally {
                    agent.cancel()
                    val ended = result.await()
                    instrumentation.sendStatus(
                        0,
                        Bundle().apply { putString("skydive", "${ended.summary} Steps: ${agent.steps.map { it.detail }}") },
                    )
                    assertEquals(TaskStatus.COMPLETED, ended.status)
                }
            }
        }
    }

    @Test
    fun liveDarkThemeFromComposerOnDedicatedEmulator() =
        liveComposer("Turn on Dark theme in Android Settings.", "com.android.settings") {
            it.executeShellCommand("cmd uimode night").trim() == "Night mode: yes"
        }

    /** Replaces every microphone sample with 48 kHz mono PCM or silence. No typed messages or retries. */
    @Test
    fun liveSpokenRequestAndFollowUpOnDedicatedEmulator() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("evaLiveSkydive") == "true" && args.getString("evaSkydiveFixture") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone") && args.getString("evaSpeechFixture") == "true")
        check(MicrophonePermission.isGranted(app) && skydiveInkAvailable(app)) { "Grant microphone and overlay access to EVA Debug." }
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

        fun clip(name: String): ByteArray {
            val pipe = automation.executeShellCommand("cat /data/local/tmp/eva-$name.pcm")
            return ParcelFileDescriptor.AutoCloseInputStream(pipe).use { it.readBytes() }.also {
                require(it.size in 96_000..1_920_000 && it.size % 2 == 0)
            }
        }
        val tap = clip("tap")
        val ask = clip("ask")
        val speech = AtomicReference(java.nio.ByteBuffer.allocate(0))
        val formatValid = AtomicBoolean(true)
        val media =
            WebRtcMediaSessionFactory(
                app,
                screenSpeech = { buffer, format, channels, rate, bytes, timestamp ->
                    if (format != AudioFormat.ENCODING_PCM_16BIT || channels != 1 || rate != 48_000) formatValid.set(false)
                    val audio = speech.get()
                    buffer.clear()
                    repeat(bytes) { buffer.put(if (audio.hasRemaining()) audio.get() else 0) }
                    buffer.rewind()
                    timestamp
                },
            )
        val token = portalToken()
        val portal = PortalClient(token = { token })
        val inspector = PortalBackend(portal, backend = "portal")
        val signaling = SkydiveSignaling(subscriptionAccess(args, app), Wording.bundled, "low", replies = SkydiveSignaling.Replies.OVERLAY)
        val guarded =
            object : PortalTransport by portal {
                override suspend fun command(command: PortalCommand) {
                    val screen = inspector.observe()
                    check(screen.packageName == "com.colonelpanic.eva.devicefixture" && command.method == "tap")
                    val button = screen.elements.single { it.contentDescription == "probe-increment" }.bounds
                    check(
                        command.params
                            .getValue("x")
                            .jsonPrimitive.int in button.left until button.right,
                    )
                    check(
                        command.params
                            .getValue("y")
                            .jsonPrimitive.int in button.top until button.bottom,
                    )
                    check(screen.elements.any { it.text == "Count: 0" })
                    portal.command(command)
                }
            }
        val android = AndroidSkydiveSession(app, media, signaling, listOf(ScreenRoute("portal", guarded)), microphone = { null }) { null }
        val labels = Channel<String>(Channel.UNLIMITED)
        val screen =
            object : SkydiveSession by android {
                override suspend fun draw(ink: SkydiveInk): String? =
                    android.draw(ink).also { problem ->
                        if (problem == null) (ink as? SkydiveInk.Mark)?.label?.let(labels::trySend)
                    }
            }
        val agent = SkydiveTaskAgent(screen)
        val listening = MutableStateFlow(false)
        runBlocking {
            withTimeout(75_000) {
                val initial = inspector.observe()
                check(initial.packageName == "com.colonelpanic.eva.devicefixture" && initial.elements.any { it.text == "Count: 0" })
                val result =
                    async {
                        agent.run("") { progress ->
                            if (progress.message == "Skydive · Listening and watching") listening.value = true
                        }
                    }
                try {
                    listening.first { it }
                    delay(3_000)
                    check(agent.steps.isEmpty()) { "Skydive acted before the first spoken request." }
                    val start = SystemClock.elapsedRealtime()
                    instrumentation.sendStatus(0, Bundle().apply { putString("skydive", "Tap audio at $start ms") })
                    speech.set(java.nio.ByteBuffer.wrap(tap))
                    while (inspector.observe().elements.none { it.text == "Count: 1" }) delay(100)
                    val elapsed = SystemClock.elapsedRealtime() - start
                    delay(4_000)
                    assertTrue(result.isActive && !speech.get().hasRemaining())
                    while (labels.tryReceive().isSuccess) {
                        // The action confirmation precedes the answer to the follow-up.
                    }
                    val second = SystemClock.elapsedRealtime()
                    instrumentation.sendStatus(0, Bundle().apply { putString("skydive", "Question audio at $second ms") })
                    speech.set(java.nio.ByteBuffer.wrap(ask))
                    val one = Regex("""\b(1|one)\b""", RegexOption.IGNORE_CASE)
                    var reply = labels.receive()
                    while (!one.containsMatchIn(reply)) reply = labels.receive()
                    val answered = SystemClock.elapsedRealtime() - second
                    delay(3_000)
                    assertTrue(result.isActive && formatValid.get())
                    assertEquals(1, agent.effects)
                    assertEquals(0L, agent.revision)
                    instrumentation.sendStatus(
                        0,
                        Bundle().apply {
                            putString(
                                "skydive",
                                "Spoken tap in $elapsed ms. Spoken follow-up drew [$reply] in $answered ms.",
                            )
                        },
                    )
                } finally {
                    agent.cancel()
                    val ended = result.await()
                    instrumentation.sendStatus(
                        0,
                        Bundle().apply { putString("skydive", "${ended.summary} Steps: ${agent.steps.map { it.detail }}") },
                    )
                }
            }
        }
    }

    @Test
    fun liveQuestionFromComposerOnDedicatedEmulator() =
        liveComposer("What number is the counter showing?", "com.colonelpanic.eva.devicefixture", readReply = true) {
            Regex("""\b(0|zero)\b""", RegexOption.IGNORE_CASE).containsMatchIn(
                app.controller.state.value.skydiveReply
                    .orEmpty(),
            )
        }

    @Test
    fun liveListeningFromComposerOnDedicatedEmulator() =
        liveComposer(null, "com.colonelpanic.eva.devicefixture") {
            app.controller.taskSnapshots.value
                .singleOrNull()
                ?.progress == "Skydive · Listening and watching"
        }

    private fun liveComposer(
        goal: String?,
        target: String,
        readReply: Boolean = false,
        shown: (UiDevice) -> Boolean,
    ) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("evaLiveSkydive") == "true" && args.getString("evaSkydiveFixture") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone"))
        check(!app.chatGpt.signedIn) { "Use an empty test emulator." }
        val configurator = Configurator.getInstance()
        val automationFlags = configurator.uiAutomationFlags
        configurator.setUiAutomationFlags(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val device = UiDevice.getInstance(instrumentation)
        val controller = app.controller
        try {
            check(device.currentPackageName == target) { "Open $target on the emulator before the test." }
            check(!shown(device)) { "Reset the emulator to the starting state." }
            app.capabilities.saveDeviceTask(app.capabilities.deviceTask.copy(backends = listOf("portal"), reasoningEffort = "low"))
            app.capabilities.saveScreenControl(true)
            app.capabilities.savePortalToken(portalToken())
            app.chatGpt.save(loadSubscriptionTokens(checkNotNull(args.getString("credentialPort")).toInt()))
            runBlocking {
                withTimeout(10_000) {
                    val previous = controller.state.first { !it.isLoading }.threadId
                    instrumentation.runOnMainSync { controller.newThread() }
                    controller.state.first { it.threadId != previous && it.entries.isEmpty() }
                }
            }
            // The notification reopens the singleTask activity with a different intent.
            device.executeShellCommand("am start -W -n ${app.packageName}/${MainActivity::class.java.name}")
            runBlocking {
                withTimeout(100_000) {
                    checkNotNull(device.wait(Until.findObject(By.text("Skydive")), 10_000)).click()
                    val launch =
                        if (goal == null) {
                            checkNotNull(device.wait(Until.findObject(By.text("Start listening").enabled(true)), 8_000))
                        } else {
                            checkNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText").enabled(true)), 8_000)).text =
                                goal
                            delay(1_400)
                            checkNotNull(device.wait(Until.findObject(By.desc("Send").enabled(true)), 5_000))
                        }
                    val start = SystemClock.elapsedRealtime()
                    launch.click()
                    val task = controller.taskSnapshots.first { it.isNotEmpty() }.single()
                    assertEquals(goal ?: "Start listening", task.request)
                    app.backgroundSince.first { it != null }
                    val said = mutableSetOf<String>()
                    while (!shown(device)) {
                        controller.taskSnapshots.value
                            .singleOrNull()
                            ?.progress
                            ?.let(said::add)
                        delay(100)
                    }
                    val elapsed = SystemClock.elapsedRealtime() - start
                    delay(3_000)
                    val live = controller.taskSnapshots.value.single { it.taskId == task.taskId }
                    val notifications = app.getSystemService(NotificationManager::class.java)
                    val notification =
                        notifications.activeNotifications.map { it.notification }.single {
                            it.actions?.any { action -> action.title.toString() == "End Skydive" } == true
                        }
                    assertEquals(target, device.currentPackageName)
                    if (readReply) {
                        val reply = checkNotNull(controller.state.value.skydiveReply)
                        assertTrue(
                            notification.extras
                                .getCharSequence(Notification.EXTRA_TEXT)
                                .toString()
                                .contains(reply),
                        )

                        suspend fun openReply() {
                            check(device.openNotification())
                            checkNotNull(device.wait(Until.findObject(By.text("Skydive · Live session")), 5_000)).click()
                            app.backgroundSince.first { it == null }
                            check(device.wait(Until.hasObject(By.text("Latest reply")), 8_000))
                            check(device.wait(Until.hasObject(By.text(reply)), 5_000))
                        }
                        openReply()
                        checkNotNull(device.wait(Until.findObject(By.text("Resume")), 5_000)).click()
                        app.backgroundSince.first { it != null }
                        check(device.wait(Until.hasObject(By.pkg(target)), 5_000))
                        assertEquals(
                            task.taskId,
                            controller.taskSnapshots.value
                                .single()
                                .taskId,
                        )
                        openReply()
                        checkNotNull(device.wait(Until.findObject(By.text("End Skydive")), 5_000)).click()
                    } else {
                        notification.actions
                            .single { it.title.toString() == "End Skydive" }
                            .actionIntent
                            .send()
                    }
                    controller.taskSnapshots.first { tasks -> tasks.none { it.taskId == task.taskId } }
                    val receipt = app.invocations.history().single { it.turnId == task.taskId }
                    assertEquals(receipt.message, InvocationStatus.COMPLETED, receipt.status)
                    if (readReply) {
                        check(device.wait(Until.gone(By.text("Latest reply")), 5_000))
                        device.pressBack()
                    } else {
                        assertEquals(target, device.currentPackageName)
                    }
                    instrumentation.sendStatus(
                        0,
                        Bundle().apply {
                            putString("skydive", "Shown in $elapsed ms. Progress: $said then ${live.progress}. ${receipt.message}")
                        },
                    )
                    delay(2_000)
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                controller.state.value.skydiveTurnId
                    ?.let(controller::stopTask)
            }
            app.chatGpt.clear()
            app.capabilities.savePortalToken("")
            app.getSharedPreferences("eva.secrets", Context.MODE_PRIVATE).edit(commit = true) {}
            configurator.setUiAutomationFlags(automationFlags)
        }
    }

    @Test
    fun livePortalCounterOnDedicatedEmulator() = liveFixture("portal")

    @Test
    fun liveShizukuTypingOnDedicatedEmulator() = liveFixture("shizuku", typing = true)

    private fun liveFixture(
        backend: String,
        typing: Boolean = false,
    ) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("evaLiveSkydive") == "true" && args.getString("evaSkydiveFixture") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone") || Build.FINGERPRINT.contains("emulator"))
        val host = if (backend == "shizuku") checkNotNull(app.deviceControlHost) else null
        val transport =
            if (host != null) {
                ShizukuPortalTransport(host)
            } else {
                val token = portalToken()
                PortalClient(token = { token })
            }
        val inspector = PortalBackend(transport, backend = backend)
        val target = if (typing) "probe-input" else "probe-increment"
        val sample = "plum"
        var typed = ""

        suspend fun fixture() =
            inspector.observe().also {
                check(it.packageName == "com.colonelpanic.eva.devicefixture") { "Open the EVA cross-app fixture on the test emulator." }
            }
        val guarded =
            object : PortalTransport by transport {
                override suspend fun screenshot(): ByteArray {
                    fixture()
                    return transport.screenshot()
                }

                override suspend fun command(command: PortalCommand) {
                    val element = fixture().elements.first { it.contentDescription == target }
                    if (typing && command.method == "keyboard/input") {
                        check(element.focused)
                        val value =
                            command.params
                                .getValue("base64_text")
                                .jsonPrimitive.content
                        typed += String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8)
                        check(sample.startsWith(typed))
                        return transport.command(command)
                    }
                    check(command.method == "tap")
                    val button = element.bounds
                    check(
                        command.params
                            .getValue("x")
                            .jsonPrimitive.int in button.left until button.right,
                    )
                    check(
                        command.params
                            .getValue("y")
                            .jsonPrimitive.int in button.top until button.bottom,
                    )
                    transport.command(command)
                }
            }
        val route =
            if (host == null) {
                ScreenRoute(backend, guarded)
            } else {
                ScreenRoute(backend, guarded, capture = {
                    fixture()
                    host.videoFrame()
                })
            }
        val signaling = SkydiveSignaling(subscriptionAccess(args, app), Wording.bundled, "low")
        val agent = SkydiveTaskAgent(AndroidSkydiveSession(app, WebRtcMediaSessionFactory(app), signaling, listOf(route)) { null })
        runBlocking {
            withTimeout(10_000) {
                if (host != null) {
                    while (!rikka.shizuku.Shizuku.pingBinder()) delay(100)
                    check(host.unavailableReason() == null) { host.accessStatus() }
                }
                check(fixture().elements.any { it.text == "Count: 0" }) { "Reset the fixture before testing." }
            }
            val goal =
                if (typing) {
                    "Type $sample into the Probe text field. Leave it there."
                } else {
                    "Tap Increment counter once. Verify the counter reads 1."
                }
            val start = SystemClock.elapsedRealtime()
            val result =
                withTimeout(45_000) {
                    agent.runUntil(goal) {
                        val screen = fixture().elements
                        if (typing) {
                            screen
                                .first {
                                    it.contentDescription == target
                                }.text == sample
                        } else {
                            screen.any { it.text == "Count: 1" }
                        }
                    }
                }
            val elapsed = SystemClock.elapsedRealtime() - start
            instrumentation.sendStatus(0, Bundle().apply { putString("skydive", "$backend fixture in $elapsed ms. ${result.summary}") })
            if (typing) {
                assertEquals(result.summary, sample, typed)
                assertEquals(sample, fixture().elements.first { it.contentDescription == target }.text)
                assertTrue(agent.steps.none { sample in it.detail })
            } else {
                assertTrue(result.summary, fixture().elements.any { it.text == "Count: 1" })
                assertEquals(1, agent.effects)
            }
            assertEquals(TaskStatus.COMPLETED, result.status)
        }
    }

    private fun portalToken(): String {
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val pipe = automation.executeShellCommand("content query --uri content://com.mobilerun.portal/auth_token")
        val response = ParcelFileDescriptor.AutoCloseInputStream(pipe).bufferedReader().use { it.readText().trim() }
        val token =
            runCatching {
                Json
                    .parseToJsonElement(response.substringAfter("result="))
                    .jsonObject
                    .getValue("result")
                    .jsonPrimitive.content
            }.getOrNull()
        check(!token.isNullOrBlank()) { "Enable Portal on the test emulator." }
        return token
    }

    private class Sandbox : PortalTransport {
        private val targets = listOf(Rect(90, 350, 525, 570), Rect(570, 1270, 990, 1490))

        @Volatile var step = 0

        @Volatile var frames = 0
        var onFirstTap: (() -> Unit)? = null
        val taps = mutableListOf<Long>()

        fun frame(): ScreenFrame {
            frames++
            val current = step
            val bitmap = createBitmap(1080, 1920)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 68f
                    textAlign = Paint.Align.CENTER
                }
            canvas.drawText(if (current == 2) "ALL DONE" else "Step ${current + 1} of 2", 540f, 190f, paint)

            fun draw(
                rect: Rect,
                orange: Boolean,
            ) {
                paint.color = if (orange) Color.rgb(202, 81, 0) else Color.rgb(15, 80, 224)
                canvas.drawRect(rect, paint)
                paint.color = Color.WHITE
                canvas.drawText(if (orange) "Orange" else "Blue", rect.centerX().toFloat(), rect.centerY() + 22f, paint)
            }
            val change = onFirstTap != null && current == 1
            targets.getOrNull(current)?.let { draw(it, change) }
            if (change) draw(Rect(90, 860, 525, 1080), false)
            return ScreenFrame.scaled(bitmap)
        }

        override suspend fun command(command: PortalCommand) {
            check(command.method == "tap")
            taps += SystemClock.elapsedRealtime()
            val x =
                command.params
                    .getValue("x")
                    .jsonPrimitive.int
            val y =
                command.params
                    .getValue("y")
                    .jsonPrimitive.int
            if (targets.getOrNull(step)?.contains(x, y) == true) {
                if (step == 0) onFirstTap?.invoke()
                step++
            }
        }

        override suspend fun state(): JsonObject = error("No screen access")

        override suspend fun screenshot(): ByteArray = error("No screen access")
    }
}
