package com.colonelpanic.eva.devicecontrol.skydive

import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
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
import com.colonelpanic.eva.audio.webrtc.WebRtcMediaSessionFactory
import com.colonelpanic.eva.capability.InvocationStatus
import com.colonelpanic.eva.conversation.TaskState
import com.colonelpanic.eva.conversation.TurnStatus
import com.colonelpanic.eva.conversation.prompt.Wording
import com.colonelpanic.eva.devicecontrol.ShizukuPortalTransport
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
                    SkydiveTaskAgent(connection).run("Tap the blue button shown at each step until the screen says ALL DONE.") {}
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
                    agent.run("Tap Blue on both steps until the screen says ALL DONE.") {}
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
        val device = UiDevice.getInstance(instrumentation)
        val controller = app.controller
        runBlocking { lease.acquire("test-holder") }
        try {
            // Enable the real composer without giving the test any credentials or a device lease.
            app.chatGpt.save(emptyAccount)
            ActivityScenario.launch(MainActivity::class.java).use {
                runBlocking {
                    withTimeout(30_000) {
                        checkNotNull(device.wait(Until.findObject(By.text("Skydive")), 10_000)).click()
                        val sample = "Open the Clock app"
                        checkNotNull(device.wait(Until.findObject(By.text(sample)), 5_000)).click()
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
                                notification.notification.actions?.firstOrNull { it.title.toString() == "Stop Skydive" }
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
        val signaling = SkydiveSignaling(subscriptionAccess(args, app), Wording.bundled, "low", drawing = true)
        val android = AndroidSkydiveSession(app, WebRtcMediaSessionFactory(app), signaling, listOf(ScreenRoute("portal", noInput))) { null }
        val screen =
            object : SkydiveSession by android {
                override suspend fun draw(ink: SkydiveInk): Boolean =
                    android.draw(ink).also { shown ->
                        if (shown && ink is SkydiveInk.Mark) drawing.trySend(ink)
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
                    ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input tap $x $y")).use { it.readBytes() }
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
                } finally {
                    agent.cancel()
                    result.await()
                }
            }
        }
    }

    @Test
    fun liveDarkThemeFromComposerOnDedicatedEmulator() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("evaLiveSkydive") == "true" && args.getString("evaSkydiveFixture") == "true")
        assumeTrue(Build.MODEL.startsWith("sdk_gphone"))
        check(!app.chatGpt.signedIn) { "Use an empty test emulator." }
        val configurator = Configurator.getInstance()
        val automationFlags = configurator.uiAutomationFlags
        configurator.setUiAutomationFlags(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val device = UiDevice.getInstance(instrumentation)
        val controller = app.controller
        val goal = "Turn on Dark theme in Android Settings."

        fun nightMode() = device.executeShellCommand("cmd uimode night").trim()
        try {
            check(nightMode() == "Night mode: no") { "Set the emulator to light theme to start." }
            check(device.currentPackageName == "com.android.settings") { "Open the Android Settings home screen before the test." }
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
            ActivityScenario.launch(MainActivity::class.java).use {
                runBlocking {
                    withTimeout(55_000) {
                        checkNotNull(device.wait(Until.findObject(By.text("Skydive")), 10_000)).click()
                        checkNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText").enabled(true)), 8_000)).text = goal
                        delay(1_400)
                        val start = SystemClock.elapsedRealtime()
                        checkNotNull(device.wait(Until.findObject(By.desc("Send").enabled(true)), 5_000)).click()
                        val task = controller.taskSnapshots.first { it.isNotEmpty() }.single()
                        assertEquals(goal, task.request)
                        app.backgroundSince.first { it != null }
                        controller.taskSnapshots.first { tasks -> tasks.none { it.taskId == task.taskId } }
                        val elapsed = SystemClock.elapsedRealtime() - start
                        val receipt = app.invocations.history().single { it.turnId == task.taskId }
                        assertEquals(receipt.message, InvocationStatus.COMPLETED, receipt.status)
                        assertEquals("Night mode: yes", nightMode())
                        assertEquals("com.android.settings", device.currentPackageName)
                        instrumentation.sendStatus(
                            0,
                            Bundle().apply { putString("skydive", "Dark theme enabled in $elapsed ms. ${receipt.message}") },
                        )
                        delay(2_000)
                    }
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
                    agent.run(goal) {}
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
