package com.colonelpanic.eva.data.configuration

import com.colonelpanic.eva.conversation.prompt.PromptComponent
import com.colonelpanic.eva.conversation.prompt.PromptConfig
import com.colonelpanic.eva.conversation.prompt.PromptDefaults
import com.colonelpanic.eva.conversation.prompt.VoiceCallMode
import com.colonelpanic.eva.data.PromptRepository
import com.colonelpanic.eva.providers.openai.OpenAiModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigurationCompositionTest {
    @Test
    fun `obsolete device task limits are discarded without losing other settings`() {
        val legacy =
            """
            format: eva
            version: 3
            include: [base.yaml]
            capabilities:
              deviceTask:
                backends: [shizuku]
                model: custom-worker
                skydiveEffort: none
                skydiveVoice: false
                maxSteps: 17
                maxMillis: 90000
                modelTimeoutMillis: 120000
                maxRefusals: 4
                maxScreenshots: 3
                historyLines: 42
            """.trimIndent()
        val document = EvaConfigurationCodec.decode(legacy)
        val expected =
            DeviceTaskConfiguration(
                backends = listOf("shizuku"),
                model = "custom-worker",
                skydiveEffort = "none",
                skydiveVoice = false,
                historyLines = 42,
            )
        assertEquals(expected, document.capabilities!!.deviceTask)
        val encoded = EvaConfigurationCodec.encode(document)
        listOf("maxSteps", "maxMillis", "modelTimeoutMillis", "maxRefusals", "maxScreenshots").forEach {
            assertFalse(encoded.contains(it))
        }
        val resolved =
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            "eva.yaml" to encoded,
                            "base.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(fullConfiguration())),
                        ),
                    ),
                ).configuration
        assertEquals(expected, resolved.capabilities.deviceTask)
        assertEquals(document, EvaConfigurationCodec.decode(encoded))
    }

    @Test fun `Grok settings compose and round trip without changing OpenAI choices`() {
        val original = fullConfiguration()
        val base = EvaConfigurationCodec.complete(original)
        val root =
            EvaConfigurationDocument(
                include = listOf("base.yaml"),
                voice = VoicePatch(provider = "grok", grokModel = "grok-voice-latest", grokVoice = "ara", grokReasoningEffort = "none"),
                credentials =
                    CredentialsPatch(original.credentials.required + SecretReference("provider/xai-api", "xai-api-key")),
            )
        val resolved =
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            "eva.yaml" to EvaConfigurationCodec.encode(root),
                            "base.yaml" to EvaConfigurationCodec.encode(base),
                        ),
                    ),
                ).configuration
        assertEquals(original.models, resolved.models)
        assertEquals("grok", resolved.voice.provider)
        assertEquals("ara", resolved.voice.grokVoice)
        assertEquals(root.voice, EvaConfigurationCodec.overrides(resolved, base, listOf("base.yaml")).voice)
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(resolved))
        assertEquals(resolved, EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to encoded))).configuration)
        assertEquals("openai", original.voice.provider)
        assertTrue(resolved.credentials.required.any { it.id == "provider/xai-api" })
        assertThrows(IllegalArgumentException::class.java) { resolved.voice.copy(provider = "unknown") }
        assertThrows(IllegalArgumentException::class.java) { resolved.voice.copy(grokReasoningEffort = "low") }
    }

    @Test fun `watch thresholds compose independently preserve explicit disable and migrate absent fields`() {
        val value =
            com.colonelpanic.eva.wear
                .WearGestureConfiguration(
                    enabled = true,
                    requiredPulses = 6,
                    peakRate = 7.0,
                    maxGestureMillis = 1600,
                    refractoryMillis = 4000,
                )
        val base = fullConfiguration().copy(wearGesture = value)
        val baseDoc = EvaConfigurationCodec.complete(base)
        val baseYaml = EvaConfigurationCodec.encode(baseDoc)
        assertEquals(base, EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to baseYaml))).configuration)
        val legacy = EvaConfigurationCodec.encode(baseDoc.copy(wearGesture = null))
        assertEquals(
            com.colonelpanic.eva.wear
                .WearGestureConfiguration(),
            EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to legacy))).configuration.wearGesture,
        )
        val root =
            EvaConfigurationDocument(
                include = listOf("base.yaml"),
                wearGesture =
                    com.colonelpanic.eva.wear
                        .WearGesturePatch(enabled = false, requiredPulses = 2, minAngleRadians = 0.6),
            )
        val resolved =
            EvaConfigurationCodec.resolve(
                reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(root), "base.yaml" to baseYaml)),
            )
        assertEquals(value.copy(enabled = false, requiredPulses = 2, minAngleRadians = 0.6), resolved.configuration.wearGesture)
        val overrides = EvaConfigurationCodec.overrides(resolved.configuration, baseDoc, listOf("base.yaml"))
        assertEquals(root.wearGesture, overrides.wearGesture)
        assertNull(EvaConfigurationCodec.overrides(base, baseDoc, listOf("base.yaml")).wearGesture)
        val invalid =
            root.copy(
                wearGesture =
                    com.colonelpanic.eva.wear
                        .WearGesturePatch(releaseRate = 10.0),
            )
        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(invalid), "base.yaml" to baseYaml)))
        }
    }

    @Test fun `older gesture documents default to four pulses while preserving explicit tuning`() {
        val document = EvaConfigurationCodec.complete(fullConfiguration())
        val older =
            document.copy(
                wearGesture =
                    com.colonelpanic.eva.wear
                        .WearGesturePatch(peakRate = 7.0, maxGestureMillis = 550),
            )
        val migrated = EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(older)))).configuration
        assertEquals(4, migrated.wearGesture.requiredPulses)
        assertEquals(550L, migrated.wearGesture.maxGestureMillis)
        assertEquals(7.0, migrated.wearGesture.peakRate, 0.0)
        for (count in listOf(1, 3)) {
            val invalid =
                document.copy(
                    wearGesture =
                        com.colonelpanic.eva.wear
                            .WearGesturePatch(requiredPulses = count),
                )
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(invalid))))
            }
        }
    }

    @Test
    fun `repository pins round trip and references reject mutable revisions and escaping paths`() {
        val base = fullConfiguration()
        val source = "https://github.com/colonelpanic8/eva-extensions.git"
        val revision = "a".repeat(40)
        val reference = PortablePackage("00000000-0000-0000-0000-000000000091", source, "packages/clock.json", id = "android.clock")
        val target =
            base.copy(
                packages =
                    base.packages.copy(
                        installed = listOf(reference),
                        revisions = mapOf(source to revision),
                        waitMillis = emptyMap(),
                        services = emptyList(),
                        serviceBindings = emptyList(),
                    ),
                services = EvaConfiguration.Services(emptyMap()),
                credentials = EvaConfiguration.Credentials(emptyList()),
            )

        fun resolve(config: EvaConfiguration) =
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            "eva.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(config)),
                        ),
                    ),
                ).configuration
        assertEquals(target, resolve(target))
        assertFalse(EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(target)).contains("document:"))
        assertThrows(IllegalArgumentException::class.java) {
            resolve(
                target.copy(
                    packages =
                        target.packages.copy(
                            revisions =
                                mapOf(source to "main"),
                        ),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            resolve(target.copy(packages = target.packages.copy(installed = listOf(reference.copy(url = "packages/../secret.json")))))
        }
        val override = target.copy(packages = target.packages.copy(installed = listOf(reference.copy(revision = "b".repeat(40)))))
        assertEquals(override, resolve(override))
        val included = EvaConfigurationCodec.complete(target)
        val moved = target.copy(packages = target.packages.copy(revisions = mapOf(source to "c".repeat(40))))
        val root = EvaConfigurationCodec.overrides(moved, included, listOf("base.yaml"))
        assertNull(root.packages?.installed)
        assertEquals(moved.packages.revisions, root.packages?.revisions)
        assertEquals(
            moved,
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            "eva.yaml" to EvaConfigurationCodec.encode(root),
                            "base.yaml" to EvaConfigurationCodec.encode(included),
                        ),
                    ),
                ).configuration,
        )
        assertNull(EvaConfigurationCodec.overrides(target, included, listOf("base.yaml")).packages)
    }

    @Test
    fun `tool confirmation and defaults round trip from YAML, inherit, and reject unknown levels`() {
        val yaml =
            """
            format: eva
            version: 4
            include: [base.yaml]
            tools:
              extension.com.example.tasks.start_task:
                confirm: always
                defaults:
                  workspace: worktree
                  modelOptions: effort=high
            """.trimIndent()
        val base = fullConfiguration()
        val files = mapOf("eva.yaml" to yaml, "base.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(base)))
        val resolved = EvaConfigurationCodec.resolve(reader(files)).configuration
        val expected =
            mapOf(
                "extension.com.example.tasks.start_task" to
                    ToolPatch("always", mapOf("modelOptions" to "effort=high", "workspace" to "worktree")),
            )
        assertEquals(expected, resolved.tools)
        val complete = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(resolved))
        assertEquals(resolved, EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to complete))).configuration)
        assertEquals(
            emptyMap<String, ToolPatch>(),
            EvaConfigurationCodec
                .resolve(
                    reader(files - "eva.yaml" + ("eva.yaml" to files.getValue("base.yaml"))),
                ).configuration.tools,
        )
        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(reader(files + ("eva.yaml" to yaml.replace("confirm: always", "confirm: sometimes"))))
        }
    }

    @Test
    fun `web research settings round trip compose and default for older configurations`() {
        val defaults =
            com.colonelpanic.eva.web
                .WebResearchConfiguration()
        val options = defaults.copy(enabled = false, model = "research-custom", effort = "medium", timeoutSeconds = 30)
        val base = fullConfiguration()
        val current = base.copy(capabilities = base.capabilities.copy(webResearch = options))
        val document = EvaConfigurationCodec.complete(current)
        val encoded = EvaConfigurationCodec.encode(document)
        assertEquals(current, EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to encoded))).configuration)
        val legacy = document.copy(capabilities = document.capabilities!!.copy(webResearch = null))
        assertEquals(
            defaults,
            EvaConfigurationCodec
                .resolve(
                    reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(legacy))),
                ).configuration.capabilities.webResearch,
        )
        val root =
            EvaConfigurationDocument(
                include = listOf("base.yaml"),
                capabilities = CapabilitiesPatch(webResearch = document.capabilities!!.webResearch),
            )
        val resolved =
            EvaConfigurationCodec.resolve(
                reader(
                    mapOf(
                        "eva.yaml" to EvaConfigurationCodec.encode(root),
                        "base.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(base)),
                    ),
                ),
            )
        assertEquals(options, resolved.configuration.capabilities.webResearch)
        assertEquals(base.capabilities.deviceTask, resolved.configuration.capabilities.deviceTask)
        val timeoutOnly = root.copy(capabilities = CapabilitiesPatch(webResearch = WebResearchPatch(timeoutSeconds = 55)))
        val composed =
            EvaConfigurationCodec.resolve(
                reader(
                    mapOf(
                        "eva.yaml" to EvaConfigurationCodec.encode(timeoutOnly),
                        "base.yaml" to encoded,
                    ),
                ),
            )
        assertEquals(options.copy(timeoutSeconds = 55), composed.configuration.capabilities.webResearch)
        val timeoutOverride = EvaConfigurationCodec.overrides(composed.configuration, document, listOf("base.yaml"))
        assertEquals(WebResearchPatch(timeoutSeconds = 55), timeoutOverride.capabilities!!.webResearch)
        val inherited = EvaConfigurationCodec.overrides(current, document, listOf("base.yaml"))
        assertNull(inherited.capabilities)
        for (invalid in listOf("timeoutSeconds: 4", "timeoutSeconds: 61", "model: ''")) {
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.decode("format: eva\nversion: 3\ncapabilities:\n  webResearch:\n    $invalid\n")
            }
        }
    }

    @Test fun `unsupported research effort loads at low with a notice while none remains supported`() {
        val document = EvaConfigurationCodec.complete(fullConfiguration())
        for (effort in listOf("minimal", "unknown")) {
            val patched =
                document.copy(
                    capabilities =
                        document.capabilities!!.copy(
                            webResearch = WebResearchPatch(model = "research-custom", effort = effort, timeoutSeconds = 30),
                        ),
                )
            val resolved = EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(patched))))
            assertEquals("low", resolved.configuration.capabilities.webResearch.effort)
            assertEquals("research-custom", resolved.configuration.capabilities.webResearch.model)
            assertEquals(30, resolved.configuration.capabilities.webResearch.timeoutSeconds)
            assertTrue(resolved.notices.single().contains("replaced with low"))
            val overridden =
                EvaConfigurationDocument(
                    include = listOf("base.yaml"),
                    capabilities = CapabilitiesPatch(webResearch = WebResearchPatch(effort = "medium")),
                )
            val valid =
                EvaConfigurationCodec.resolve(
                    reader(
                        mapOf(
                            "eva.yaml" to EvaConfigurationCodec.encode(overridden),
                            "base.yaml" to EvaConfigurationCodec.encode(patched),
                        ),
                    ),
                )
            assertEquals("medium", valid.configuration.capabilities.webResearch.effort)
            assertTrue(valid.notices.isEmpty())
        }
        val none = document.copy(capabilities = document.capabilities!!.copy(webResearch = WebResearchPatch(effort = "none")))
        val resolved = EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(none))))
        assertEquals("none", resolved.configuration.capabilities.webResearch.effort)
        assertTrue(resolved.notices.isEmpty())
    }

    @Test
    fun `stall period round trips composes and old configurations default to three minutes`() {
        val base = fullConfiguration()
        val expected = base.copy(capabilities = base.capabilities.copy(stallPeriodSeconds = 900))
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(expected))
        assertEquals(expected, EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration)
        val override = EvaConfigurationCodec.overrides(expected, EvaConfigurationCodec.complete(base), listOf("base.yaml"))
        assertEquals(CapabilitiesPatch(stallPeriodSeconds = 900), override.capabilities)
        assertEquals(
            expected,
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(override),
                            "base.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(base)),
                        ),
                    ),
                ).configuration,
        )
        val old = encoded.lines().filterNot { it.trim().startsWith("stallPeriodSeconds:") }.joinToString("\n")
        assertEquals(
            180,
            EvaConfigurationCodec
                .resolve(
                    reader(mapOf(EvaConfigurationCodec.FILE_NAME to old)),
                ).configuration.capabilities.stallPeriodSeconds,
        )
        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(
                reader(
                    mapOf(EvaConfigurationCodec.FILE_NAME to encoded.replace("stallPeriodSeconds: 900", "stallPeriodSeconds: 0")),
                ),
            )
        }
    }

    @Test
    fun `call agent turn detection round trips composes per field and rejects values the API refuses`() {
        val defaults =
            com.colonelpanic.eva.call
                .CallAgentTuning()
        val base = fullConfiguration()
        val tuned = defaults.copy(vadThreshold = 0.75, vadSilenceMillis = 1_200, voice = "cedar")
        val expected = base.copy(capabilities = base.capabilities.copy(callAgent = tuned))
        val baseDocument = EvaConfigurationCodec.complete(base)
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(expected))
        assertTrue(encoded.contains("vadSilenceMillis: 1200"))
        assertEquals(expected, EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration)
        assertEquals(
            defaults,
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            EvaConfigurationCodec.FILE_NAME to
                                EvaConfigurationCodec.encode(
                                    baseDocument.copy(capabilities = baseDocument.capabilities!!.copy(callAgent = null)),
                                ),
                        ),
                    ),
                ).configuration.capabilities.callAgent,
        )
        val override = EvaConfigurationCodec.overrides(expected, baseDocument, listOf("base.yaml"))
        assertEquals(
            CapabilitiesPatch(callAgent = CallAgentPatch(vadThreshold = 0.75, vadSilenceMillis = 1_200, voice = "cedar")),
            override.capabilities,
        )
        val silenceOnly =
            EvaConfigurationDocument(
                include = listOf("base.yaml"),
                capabilities = CapabilitiesPatch(callAgent = CallAgentPatch(vadSilenceMillis = 600)),
            )
        assertEquals(
            tuned.copy(vadSilenceMillis = 600),
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(silenceOnly),
                            "base.yaml" to encoded,
                        ),
                    ),
                ).configuration.capabilities.callAgent,
        )
        for (invalid in listOf(
            "vadThreshold: 1.5",
            "vadThreshold: -0.1",
            "vadSilenceMillis: -1",
            "vadPrefixPaddingMillis: -5",
            "voice: ' '",
        )) {
            val error =
                assertThrows(IllegalArgumentException::class.java) {
                    EvaConfigurationCodec.decode("format: eva\nversion: 3\ncapabilities:\n  callAgent:\n    $invalid\n")
                }
            assertTrue(error.message, error.message!!.startsWith("capabilities.callAgent:"))
        }
        assertEquals(
            30_000,
            EvaConfigurationCodec
                .decode("format: eva\nversion: 3\ncapabilities:\n  callAgent:\n    vadSilenceMillis: 30000\n")
                .capabilities!!
                .callAgent!!
                .materialize()
                .vadSilenceMillis,
        )
    }

    @Test
    fun `listening in on new calls defaults off round trips when turned on and composes`() {
        val base = fullConfiguration()
        assertFalse(base.capabilities.callAgent.listenInByDefault)
        // A file written before the setting existed has no such key and must not start listening in.
        assertFalse(
            EvaConfigurationCodec
                .decode("format: eva\nversion: 3\ncapabilities:\n  callAgent:\n    vadThreshold: 0.7\n")
                .capabilities!!
                .callAgent!!
                .materialize()
                .listenInByDefault,
        )
        val on = base.copy(capabilities = base.capabilities.copy(callAgent = base.capabilities.callAgent.copy(listenInByDefault = true)))
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(on))
        assertTrue(encoded.contains("listenInByDefault: true"))
        assertEquals(on, EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration)
        assertEquals(
            CapabilitiesPatch(callAgent = CallAgentPatch(listenInByDefault = true)),
            EvaConfigurationCodec.overrides(on, EvaConfigurationCodec.complete(base), listOf("base.yaml")).capabilities,
        )
        val thresholdOnly =
            EvaConfigurationDocument(
                include = listOf("base.yaml"),
                capabilities = CapabilitiesPatch(callAgent = CallAgentPatch(vadThreshold = 0.8)),
            )
        val composed =
            EvaConfigurationCodec
                .resolve(
                    reader(mapOf(EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(thresholdOnly), "base.yaml" to encoded)),
                ).configuration.capabilities.callAgent
        assertTrue(composed.listenInByDefault)
        assertEquals(0.8, composed.vadThreshold, 0.0)
    }

    @Test
    fun `unverified WhatsApp route defaults off and its choice restores and composes`() {
        val base = fullConfiguration()
        assertFalse(base.capabilities.callAgent.whatsAppEnabled)
        // A file written before the setting existed has no such key and must not start WhatsApp calling.
        assertFalse(
            EvaConfigurationCodec
                .decode("format: eva\nversion: 3\ncapabilities:\n  callAgent:\n    vadThreshold: 0.7\n")
                .capabilities!!
                .callAgent!!
                .materialize()
                .whatsAppEnabled,
        )
        val on = base.copy(capabilities = base.capabilities.copy(callAgent = base.capabilities.callAgent.copy(whatsAppEnabled = true)))
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(on))
        assertTrue(encoded.contains("whatsAppEnabled: true"))
        assertEquals(on, EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration)
        assertEquals(
            CapabilitiesPatch(callAgent = CallAgentPatch(whatsAppEnabled = true)),
            EvaConfigurationCodec.overrides(on, EvaConfigurationCodec.complete(base), listOf("base.yaml")).capabilities,
        )
        val thresholdOnly =
            EvaConfigurationDocument(
                include = listOf("base.yaml"),
                capabilities = CapabilitiesPatch(callAgent = CallAgentPatch(vadThreshold = 0.8)),
            )
        val composed =
            EvaConfigurationCodec
                .resolve(
                    reader(mapOf(EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(thresholdOnly), "base.yaml" to encoded)),
                ).configuration.capabilities.callAgent
        assertTrue(composed.whatsAppEnabled)
        assertEquals(0.8, composed.vadThreshold, 0.0)
    }

    @Test
    fun `verbose logging round trips composes and is absent from files that leave it off`() {
        val base = fullConfiguration()
        assertFalse(base.diagnostics.verboseLogging)
        assertFalse(EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(base)).contains("diagnostics"))
        val verbose = base.copy(diagnostics = EvaConfiguration.Diagnostics(verboseLogging = true))
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(verbose))
        assertTrue(encoded.contains("diagnostics:\n  verboseLogging: true"))
        assertEquals(verbose, EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration)

        val override = EvaConfigurationCodec.overrides(base, EvaConfigurationCodec.complete(verbose), listOf("base.yaml"))
        assertEquals(DiagnosticsPatch(verboseLogging = false), override.diagnostics)
        assertEquals(
            base,
            EvaConfigurationCodec
                .resolve(
                    reader(mapOf(EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(override), "base.yaml" to encoded)),
                ).configuration,
        )
    }

    @Test
    fun `skills keep their exact files and a shared base can be switched off locally`() {
        val skill = "---\nname: daily-planning\ndescription: Plan the day.\n# a comment Codex keeps\n---\n\nRead the agenda first.\n"
        val openai = "interface:\n  display_name: \"Daily planning\"\n"
        val base = fullConfiguration()
        val withSkill =
            base.copy(
                skills = EvaConfiguration.Skills(listOf(PortableSkill(skill, openai, "https://example.com/daily-planning/SKILL.md"))),
            )
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(withSkill))
        val resolved = EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration
        assertEquals(withSkill, resolved)
        assertEquals(
            skill,
            resolved.skills.installed
                .single()
                .skill,
        )
        assertFalse(EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(base)).contains("skills"))

        val switchedOff = withSkill.copy(skills = withSkill.skills.copy(disabled = listOf("daily-planning")))
        val override = EvaConfigurationCodec.overrides(switchedOff, EvaConfigurationCodec.complete(withSkill), listOf("base.yaml"))
        assertEquals(SkillsPatch(disabled = listOf("daily-planning")), override.skills)
        assertEquals(
            switchedOff,
            EvaConfigurationCodec
                .resolve(
                    reader(mapOf(EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(override), "base.yaml" to encoded)),
                ).configuration,
        )

        for (invalid in listOf(listOf(PortableSkill("no frontmatter")), listOf(PortableSkill(skill), PortableSkill(skill)))) {
            val document = EvaConfigurationCodec.complete(base.copy(skills = EvaConfiguration.Skills(invalid)))
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.resolve(
                    reader(
                        mapOf(
                            EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(document.copy(skills = SkillsPatch(invalid))),
                        ),
                    ),
                )
            }
        }
    }

    @Test
    fun `bearer reference kind round trips and mismatched kinds are rejected`() {
        val current = fullConfiguration()
        val reference = EvaConfigurationCodec.serviceSecretId(SERVICE_NAME, "bearer")
        val bearer =
            current.copy(
                packages =
                    current.packages.copy(
                        installed =
                            current.packages.installed.map {
                                it.copy(
                                    document =
                                        requireNotNull(it.document).replace(
                                            "\"credential\": \"example\"",
                                            "\"credential\": \"example\", \"credentialScheme\": \"bearer\"",
                                        ),
                                )
                            },
                    ),
                services = EvaConfiguration.Services(mapOf(SERVICE_NAME to HttpServiceDefinition(SERVICE_ORIGIN, reference))),
                credentials = EvaConfiguration.Credentials(listOf(SecretReference(reference, "http-bearer", SERVICE_ORIGIN))),
            )
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(bearer))
        assertEquals(bearer, EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration)
        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded.replace("http-bearer", "http-basic"))))
        }
    }

    @Test
    fun `format and version are emitted and required`() {
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationDocument())

        assertTrue(encoded.contains("format: eva\n"))
        assertTrue(encoded.contains("version: 4\n"))
        val missingFormat =
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.decode("version: 2\n")
            }
        val missingVersion =
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.decode("format: eva\n")
            }
        assertTrue(missingFormat.message.orEmpty().contains("format"))
        assertTrue(missingVersion.message.orEmpty().contains("version"))
    }

    @Test
    fun `a document written before the speech leg had its own effort still resolves`() {
        val expected = fullConfiguration()
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(expected))
        val older = encoded.lines().filterNot { it.trim().startsWith("voiceReasoningEffort:") }.joinToString("\n")

        assertTrue(encoded.contains("voiceReasoningEffort:"))
        val resolved = EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to older))).configuration
        assertEquals(OpenAiModels.VOICE_REASONING_EFFORT, resolved.models.voiceReasoningEffort)
        assertEquals(expected.models.reasoningEffort, resolved.models.reasoningEffort)
    }

    @Test
    fun `a retired open external call mode keeps calls open through the prompt`() {
        val complete =
            EvaConfigurationCodec.complete(
                fullConfiguration().copy(
                    prompt = EvaConfiguration.Prompt(PromptRepository.DEFAULT_SOURCE, PromptDefaults.config.components),
                ),
            )
        val legacy =
            EvaConfigurationCodec
                .encode(
                    complete,
                ).replace("  lookupRetries: 2\n", "  lookupRetries: 2\n  oneShotExternal: false\n")
        assertTrue(legacy.contains("oneShotExternal: false"))

        val resolved = EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to legacy))).configuration

        assertEquals(VoiceCallMode.OPEN_CONVERSATION, PromptConfig(resolved.prompt.components).callMode)
        assertFalse(EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(resolved)).contains("oneShotExternal"))
    }

    @Test
    fun `numbers remembered as trailing digits are dropped when the configuration loads`() {
        val legacy =
            fullConfiguration().copy(
                remembered = EvaConfiguration.Remembered(mapOf("+14155551212" to 1L, "5551212" to 2L)),
            )
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(legacy))

        val resolved = EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration

        assertEquals(mapOf("+14155551212" to 1L), resolved.remembered.chosenNumbers)
    }

    @Test
    fun `full nondefault configuration encodes and resolves deterministically`() {
        val expected = fullConfiguration()
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(expected))

        assertEquals(encoded, EvaConfigurationCodec.encode(EvaConfigurationCodec.decode(encoded)))
        assertEquals(
            expected,
            EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration,
        )
    }

    @Test
    fun `version one package service remains readable and next complete write uses version three`() {
        val current = fullConfiguration()
        val legacyCredential = EvaConfigurationCodec.packageSecretId(INSTALLED_INSTANCE)
        val legacy =
            current.copy(
                packages =
                    current.packages.copy(
                        services = listOf(HttpServiceBinding(INSTALLED_INSTANCE, SERVICE_ORIGIN, legacyCredential)),
                        serviceBindings = emptyList(),
                    ),
                services = EvaConfiguration.Services(emptyMap()),
                credentials =
                    current.credentials
                        .copy(
                            required =
                                current.credentials.required.filterNot { it.id.startsWith("service/") } +
                                    SecretReference(legacyCredential, "http-basic", SERVICE_ORIGIN),
                        ).let { it.copy(required = it.required.sortedBy(SecretReference::id)) },
            )
        val versionOne = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(legacy).copy(version = 1))

        assertEquals(legacy, EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to versionOne))).configuration)
        assertTrue(EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(legacy)).contains("version: 4\n"))
    }

    @Test
    fun `provider endpoints and orphan HTTP credentials are rejected`() {
        val current = fullConfiguration()
        val ignoredProviderEndpoint =
            current.copy(
                credentials =
                    current.credentials.copy(
                        required =
                            current.credentials.required +
                                SecretReference("provider/openai-api", "openai-api-key", "https://ignored.example.test"),
                    ),
            )
        val orphan =
            current.copy(
                credentials =
                    current.credentials.copy(
                        required =
                            current.credentials.required +
                                SecretReference("service/orphan/basic", "http-basic", "https://orphan.example.test"),
                    ),
            )
        val missingPackageCredential =
            current.copy(
                services =
                    current.services.copy(
                        http = current.services.http.mapValues { (_, service) -> service.copy(credential = null) },
                    ),
                credentials =
                    current.credentials.copy(
                        required = current.credentials.required.filterNot { it.id.startsWith("service/") },
                    ),
            )

        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(
                reader(
                    mapOf("eva.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(ignoredProviderEndpoint))),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(orphan)))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(
                reader(mapOf("eva.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(missingPackageCredential)))),
            )
        }
    }

    @Test
    fun `nested includes are relative and later layers then root take precedence`() {
        val original = fullConfiguration()
        val deep =
            EvaConfigurationCodec.complete(
                original.copy(models = original.models.copy(text = "deep-text", realtime = "deep-realtime")),
            )
        val middle =
            EvaConfigurationDocument(
                include = listOf("deep.yaml"),
                models = ModelsPatch(text = "middle-text"),
            )
        val late = EvaConfigurationDocument(models = ModelsPatch(realtime = "late-realtime"))
        val root =
            EvaConfigurationDocument(
                include = listOf("stack/middle.yaml", "late.yaml"),
                models = ModelsPatch(text = "root-text"),
                voice = VoicePatch(lookupRetries = 7),
            )
        val resolved =
            EvaConfigurationCodec
                .resolve(
                    reader(
                        mapOf(
                            "eva.yaml" to EvaConfigurationCodec.encode(root),
                            "stack/middle.yaml" to EvaConfigurationCodec.encode(middle),
                            "stack/deep.yaml" to EvaConfigurationCodec.encode(deep),
                            "late.yaml" to EvaConfigurationCodec.encode(late),
                        ),
                    ),
                ).configuration

        assertEquals("root-text", resolved.models.text)
        assertEquals("late-realtime", resolved.models.realtime)
        assertEquals(7, resolved.voice.lookupRetries)
        assertEquals(original.appearance, resolved.appearance)
        assertEquals(original.packages, resolved.packages)
    }

    @Test
    fun `UI override keeps partial inherited fields linked to later external edits`() {
        val original = fullConfiguration()
        val included = EvaConfigurationDocument(models = ModelsPatch(text = original.models.text))
        val root =
            EvaConfigurationCodec
                .complete(original)
                .copy(
                    include = listOf("shared-model.yaml"),
                    models =
                        ModelsPatch(
                            realtime = original.models.realtime,
                            reasoningEffort = original.models.reasoningEffort,
                        ),
                )
        val files =
            mutableMapOf(
                "eva.yaml" to EvaConfigurationCodec.encode(root),
                "shared-model.yaml" to EvaConfigurationCodec.encode(included),
            )
        val before = EvaConfigurationCodec.resolve(reader(files))
        val edited = before.configuration.copy(voice = before.configuration.voice.copy(lookupRetries = 9))
        val override = EvaConfigurationCodec.overrides(edited, before.included, before.root.include)

        assertEquals(listOf("shared-model.yaml"), override.include)
        assertNull(override.models?.text)
        assertEquals(original.models.realtime, override.models?.realtime)
        assertEquals(original.models.reasoningEffort, override.models?.reasoningEffort)

        files["eva.yaml"] = EvaConfigurationCodec.encode(override)
        files["shared-model.yaml"] =
            EvaConfigurationCodec.encode(
                included.copy(models = included.models?.copy(text = "externally-edited-text")),
            )
        val after = EvaConfigurationCodec.resolve(reader(files)).configuration

        assertEquals("externally-edited-text", after.models.text)
        assertEquals(9, after.voice.lookupRetries)
        assertEquals(original.packages, after.packages)
    }

    @Test
    fun `empty collection overrides clear inherited collections`() {
        val original = fullConfiguration()
        val files =
            mutableMapOf(
                "eva.yaml" to
                    EvaConfigurationCodec.encode(
                        EvaConfigurationDocument(include = listOf("base.yaml")),
                    ),
                "base.yaml" to EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(original)),
            )
        val inherited = EvaConfigurationCodec.resolve(reader(files))
        val cleared =
            inherited.configuration.copy(
                voice = inherited.configuration.voice.copy(endCallAfter = emptyMap()),
                prompt = inherited.configuration.prompt.copy(components = emptyList()),
                messaging = inherited.configuration.messaging.copy(replies = emptyList()),
                packages =
                    inherited.configuration.packages.copy(
                        installed = emptyList(),
                        waitMillis = emptyMap(),
                        services = emptyList(),
                        serviceBindings = emptyList(),
                    ),
                services = EvaConfiguration.Services(emptyMap()),
                extensions = inherited.configuration.extensions.copy(grants = emptyList()),
                credentials = inherited.configuration.credentials.copy(required = emptyList()),
                remembered = inherited.configuration.remembered.copy(chosenNumbers = emptyMap()),
                device = inherited.configuration.device.copy(authorizations = emptyList()),
            )
        val override = EvaConfigurationCodec.overrides(cleared, inherited.included, inherited.root.include)

        assertEquals(emptyMap<String, String>(), override.voice?.endCallAfter)
        assertEquals(emptyList<PromptComponent>(), override.prompt?.components)
        assertEquals(emptyList<String>(), override.messaging?.replies)
        assertEquals(emptyList<PortablePackage>(), override.packages?.installed)
        assertEquals(emptyMap<String, Long>(), override.packages?.waitMillis)
        assertEquals(emptyList<PackageServiceBinding>(), override.packages?.serviceBindings)
        assertEquals(emptyMap<String, HttpServiceDefinition>(), override.services?.http)
        assertEquals(emptyList<PortableGrant>(), override.extensions?.grants)
        assertEquals(emptyList<SecretReference>(), override.credentials?.required)
        assertEquals(emptyMap<String, Long>(), override.remembered?.chosenNumbers)
        assertEquals(emptyList<String>(), override.device?.authorizations)

        files["eva.yaml"] = EvaConfigurationCodec.encode(override)
        assertEquals(cleared, EvaConfigurationCodec.resolve(reader(files)).configuration)
    }

    @Test
    fun `messaging reply grants require an exact installation and signer identity`() {
        val invalid = fullConfiguration().copy(messaging = EvaConfiguration.Messaging(true, listOf("com.example.chat")))
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(invalid))

        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded)))
            }

        assertTrue(failure.message.orEmpty().contains("messaging reply identity"))
    }

    @Test
    fun `messaging bridges round-trip with their token reference and never a token`() {
        val bridges = mapOf("whatsapp" to MessagingBridgeDefinition("WhatsApp", "https://bridge.example.ts.net"))
        val reference = SecretReference("messaging/whatsapp/bearer", "http-bearer", "https://bridge.example.ts.net")
        val base = fullConfiguration()
        val configuration =
            base.copy(
                messaging = base.messaging.copy(bridges = bridges),
                credentials = EvaConfiguration.Credentials(base.credentials.required + reference),
            )
        val encoded = EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(configuration))
        assertTrue(
            encoded,
            encoded.contains("  bridges:\n    whatsapp:\n      label: WhatsApp\n      origin: https://bridge.example.ts.net\n"),
        )
        assertFalse(encoded.contains("token"))
        val resolved = EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded))).configuration
        assertEquals(bridges, resolved.messaging.bridges)
        assertTrue(reference in resolved.credentials.required)
        assertEquals(encoded, EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(resolved)))

        // An override replaces the whole bridge collection, so an empty map clears inherited bridges.
        val override =
            EvaConfigurationCodec.encode(
                EvaConfigurationDocument(
                    include = listOf("shared/base.yaml"),
                    messaging = MessagingPatch(bridges = emptyMap()),
                    credentials = CredentialsPatch(base.credentials.required),
                ),
            )
        val composed =
            EvaConfigurationCodec
                .resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to override, "shared/base.yaml" to encoded)))
                .configuration
        assertTrue(composed.messaging.bridges.isEmpty())
        assertTrue(composed.messaging.enabled)
    }

    @Test
    fun `messaging bridges need a matching credential requirement and an unreserved https identity`() {
        val base = fullConfiguration()
        val origin = "https://bridge.example.ts.net"

        fun failure(
            bridges: Map<String, MessagingBridgeDefinition>,
            credentials: List<SecretReference> = base.credentials.required,
        ): String {
            val document =
                EvaConfigurationCodec.complete(
                    base.copy(messaging = base.messaging.copy(bridges = bridges), credentials = EvaConfiguration.Credentials(credentials)),
                )
            return assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to EvaConfigurationCodec.encode(document))))
            }.message.orEmpty()
        }
        val valid = SecretReference("messaging/whatsapp/bearer", "http-bearer", origin)
        val bridge = mapOf("whatsapp" to MessagingBridgeDefinition("WhatsApp", origin))
        assertTrue(failure(bridge).contains("credential requirement is missing"))
        assertTrue(failure(bridge, base.credentials.required + valid.copy(endpoint = "https://other.example")).contains("different origin"))
        assertTrue(failure(bridge, base.credentials.required + valid.copy(kind = "http-basic")).contains("kind does not match"))
        assertTrue(failure(mapOf("sms" to MessagingBridgeDefinition("Texts", origin))).contains("service name"))
        assertTrue(failure(mapOf("WhatsApp" to MessagingBridgeDefinition("WhatsApp", origin))).contains("service name"))
        assertTrue(failure(mapOf("whatsapp" to MessagingBridgeDefinition("WhatsApp", "http://bridge.example"))).contains("HTTPS origin"))
        assertTrue(failure(mapOf("whatsapp" to MessagingBridgeDefinition("WhatsApp", "$origin/api"))).contains("HTTPS origin"))
        assertTrue(failure(emptyMap(), base.credentials.required + valid).contains("does not belong to a configured bridge"))
    }

    @Test
    fun `call keypad credentials round-trip as labelled references and reject malformed ones`() {
        val base = fullConfiguration()
        val reference = SecretReference("call/bank/pin", "call-keypad", label = "Bank PIN")

        fun encoded(credentials: List<SecretReference>) =
            EvaConfigurationCodec.encode(
                EvaConfigurationCodec.complete(
                    base.copy(credentials = EvaConfiguration.Credentials(base.credentials.required + credentials)),
                ),
            )

        fun failure(credential: SecretReference): String =
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to encoded(listOf(credential)))))
            }.message.orEmpty()

        val text = encoded(listOf(reference))
        assertTrue(text, text.contains("  - id: call/bank/pin\n    kind: call-keypad\n    label: Bank PIN\n"))
        val resolved = EvaConfigurationCodec.resolve(reader(mapOf(EvaConfigurationCodec.FILE_NAME to text))).configuration
        assertTrue(reference in resolved.credentials.required)
        assertEquals(text, EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(resolved)))
        assertTrue(failure(reference.copy(label = null)).contains("each needs one"))
        assertTrue(failure(reference.copy(label = " ")).contains("Invalid label"))
        assertTrue(failure(reference.copy(id = "call/Bank PIN")).contains("Invalid call credential reference"))
        assertTrue(failure(reference.copy(kind = "http-bearer")).contains("kind does not match"))
        assertTrue(failure(reference.copy(endpoint = "https://bank.example")).contains("does not use an endpoint"))
        assertTrue(
            failure(SecretReference("messaging/whatsapp/bearer", "http-bearer", "https://bridge.example.ts.net", "WhatsApp"))
                .contains("Only call keypad credentials take a label"),
        )
    }

    @Test
    fun `include cycles and paths escaping the selected tree are rejected`() {
        val cycle =
            mapOf(
                "eva.yaml" to
                    EvaConfigurationCodec.encode(
                        EvaConfigurationDocument(include = listOf("a.yaml")),
                    ),
                "a.yaml" to
                    EvaConfigurationCodec.encode(
                        EvaConfigurationDocument(include = listOf("b.yaml")),
                    ),
                "b.yaml" to
                    EvaConfigurationCodec.encode(
                        EvaConfigurationDocument(include = listOf("a.yaml")),
                    ),
            )

        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(reader(cycle))
        }
        listOf("../outside.yaml", "/absolute.yaml", "nested/../../outside.yaml", "nested\\outside.yaml").forEach { path ->
            assertThrows(IllegalArgumentException::class.java) {
                EvaConfigurationCodec.decode("format: eva\nversion: 2\ninclude:\n- '$path'\n")
            }
        }
    }

    @Test
    fun `cumulative include content cannot exceed one configuration budget`() {
        val padding = "#" + "x".repeat(EvaConfigurationCodec.MAX_GRAPH_BYTES / 3) + "\n"
        val files =
            mapOf(
                "eva.yaml" to
                    EvaConfigurationCodec.encode(
                        EvaConfigurationDocument(include = listOf("first.yaml", "second.yaml", "third.yaml")),
                    ),
                "first.yaml" to EvaConfigurationCodec.encode(EvaConfigurationDocument()) + padding,
                "second.yaml" to EvaConfigurationCodec.encode(EvaConfigurationDocument()) + padding,
                "third.yaml" to
                    EvaConfigurationCodec.encode(EvaConfigurationCodec.complete(fullConfiguration())) + padding,
            )

        assertTrue(files.values.all { it.toByteArray().size <= EvaConfigurationCodec.MAX_FILE_BYTES })
        assertTrue(files.values.sumOf { it.toByteArray().size.toLong() } > EvaConfigurationCodec.MAX_GRAPH_BYTES.toLong())
        assertThrows(IllegalArgumentException::class.java) {
            EvaConfigurationCodec.resolve(reader(files))
        }
    }

    private fun reader(files: Map<String, String>) = ConfigurationReader(files::get)

    private fun fullConfiguration() =
        EvaConfiguration(
            models = EvaConfiguration.Models("custom-text", "custom-realtime", "high", "medium"),
            voice =
                EvaConfiguration.Voice(
                    2,
                    quietHangUpSeconds = 12,
                    endCallAfter =
                        mapOf(
                            "eva.android.phone.dial" to "never",
                            "extension.package.$INSTALLED_INSTANCE.open" to "after_reply",
                        ),
                ),
            appearance = EvaConfiguration.Appearance(dynamicColor = true),
            capabilities =
                EvaConfiguration.Capabilities(
                    screenControl = false,
                    deviceTask =
                        DeviceTaskConfiguration(
                            backends = listOf("shizuku"),
                            portalPort = 8123,
                            model = "worker-test",
                            launchAliases = mapOf("org.example.app" to listOf("org.example.search")),
                        ),
                ),
            messaging = EvaConfiguration.Messaging(enabled = true, replies = listOf(MESSAGING_IDENTITY)),
            prompt =
                EvaConfiguration.Prompt(
                    source = "https://instructions.example.test/eva.yaml",
                    components =
                        listOf(
                            PromptComponent(
                                id = "custom",
                                title = "Custom instructions",
                                instruction = "Answer carefully.",
                            ),
                        ),
                ),
            packages =
                EvaConfiguration.Packages(
                    repositories = listOf("https://plugins.example.test/index.json"),
                    installed =
                        listOf(
                            PortablePackage(
                                instance = INSTALLED_INSTANCE,
                                source = "https://plugins.example.test/index.json",
                                url = "https://plugins.example.test/packages/example.json",
                                document = PACKAGE_DOCUMENT,
                            ),
                        ),
                    waitMillis = mapOf(INSTALLED_INSTANCE to 45_000, "typed" to 25_000, "voice" to 15_000),
                    services = emptyList(),
                    serviceBindings =
                        listOf(
                            PackageServiceBinding(
                                packageInstance = INSTALLED_INSTANCE,
                                sourceOrigin = SERVICE_ORIGIN,
                                service = SERVICE_NAME,
                            ),
                        ),
                    appliedDefaults = listOf("android.google-maps"),
                ),
            services =
                EvaConfiguration.Services(
                    mapOf(
                        SERVICE_NAME to
                            HttpServiceDefinition(
                                SERVICE_ORIGIN,
                                EvaConfigurationCodec.serviceSecretId(SERVICE_NAME),
                            ),
                    ),
                ),
            extensions =
                EvaConfiguration.Extensions(
                    grants =
                        listOf(
                            PortableGrant(
                                instance = "package:$INSTALLED_INSTANCE",
                                identity = "a".repeat(64),
                                digest = "b".repeat(64),
                                mutations = listOf("create"),
                            ),
                        ),
                ),
            spotify = EvaConfiguration.Spotify(clientId = "spotify-client"),
            credentials =
                EvaConfiguration.Credentials(
                    required =
                        listOf(
                            SecretReference(
                                id = "provider/broker",
                                kind = "broker-link",
                                endpoint = "ws://localhost:8765/device",
                            ),
                            SecretReference(
                                id = EvaConfigurationCodec.serviceSecretId(SERVICE_NAME),
                                kind = "http-basic",
                                endpoint = SERVICE_ORIGIN,
                            ),
                        ),
                ),
            remembered = EvaConfiguration.Remembered(chosenNumbers = mapOf("+14155551212" to 1_700_000_000_000)),
            device =
                EvaConfiguration.Device(
                    authorizations =
                        listOf(
                            "android.permission.READ_SMS",
                            "android.role.ASSISTANT",
                        ),
                ),
        )

    private companion object {
        const val INSTALLED_INSTANCE = "22222222-2222-2222-8222-222222222222"
        const val SERVICE_ORIGIN = "https://service.example.test"
        const val SERVICE_NAME = "example-service"
        val MESSAGING_IDENTITY = "10123:com.example.chat:1700000000000:${"a".repeat(64)}"
        val PACKAGE_DOCUMENT =
            """
            {
              "formatVersion": 1,
              "id": "community.example",
              "version": "1.2.3",
              "title": "Example service",
              "capabilities": [{
                "tool": {
                  "name": "create",
                  "title": "Create item",
                  "description": "Create an item",
                  "inputSchema": {
                    "type": "object",
                    "properties": {},
                    "required": [],
                    "additionalProperties": false
                  }
                },
                "effects": "write",
                "execution": {
                  "mode": "synchronous",
                  "requiresForeground": false,
                  "maxWaitMillis": 45000
                },
                "binding": {
                  "kind": "http",
                  "origin": "https://service.example.test",
                  "method": "POST",
                  "path": "/items",
                  "parameters": [],
                  "credential": "example",
                  "requestBody": {"fields": {}},
                  "maxResponseBytes": 4096,
                  "result": {
                    "pointer": "",
                    "maxBytes": 1024,
                    "evidence": {"pointer": "/status", "equals": "created"}
                  }
                }
              }]
            }
            """.trimIndent()
    }
}
