package com.colonelpanic.eva.data.configuration

import com.charleskorn.kaml.MultiLineStringStyle
import com.charleskorn.kaml.SingleLineStringStyle
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlException
import com.colonelpanic.eva.adapters.android.PhoneNumberKey
import com.colonelpanic.eva.adapters.declarative.PackageCodec
import com.colonelpanic.eva.adapters.declarative.PluginRepository
import com.colonelpanic.eva.adapters.declarative.httpBindings
import com.colonelpanic.eva.call.CallAgentTuning
import com.colonelpanic.eva.capability.CallEnding
import com.colonelpanic.eva.capability.ConfirmLevel
import com.colonelpanic.eva.conversation.prompt.PromptComponent
import com.colonelpanic.eva.conversation.prompt.PromptConfig
import com.colonelpanic.eva.conversation.prompt.PromptDefaults
import com.colonelpanic.eva.conversation.prompt.VoiceCallMode
import com.colonelpanic.eva.providers.grok.GrokVoiceConfiguration
import com.colonelpanic.eva.providers.openai.OpenAiModels
import com.colonelpanic.eva.skills.Skill
import com.colonelpanic.eva.wear.WearGestureConfiguration
import com.colonelpanic.eva.wear.WearGesturePatch
import com.colonelpanic.eva.web.WebResearchConfiguration
import kotlinx.serialization.Required
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URI
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class EvaConfigurationDocument(
    @Required val format: String = FORMAT,
    @Required val version: Int = VERSION,
    val include: List<String> = emptyList(),
    val models: ModelsPatch? = null,
    val voice: VoicePatch? = null,
    val appearance: AppearancePatch? = null,
    val capabilities: CapabilitiesPatch? = null,
    val messaging: MessagingPatch? = null,
    val prompt: PromptPatch? = null,
    val packages: PackagesPatch? = null,
    val services: ServicesPatch? = null,
    val extensions: ExtensionsPatch? = null,
    val spotify: SpotifyPatch? = null,
    val credentials: CredentialsPatch? = null,
    val remembered: RememberedPatch? = null,
    val device: DevicePatch? = null,
    val diagnostics: DiagnosticsPatch? = null,
    val skills: SkillsPatch? = null,
    val wearGesture: WearGesturePatch? = null,
    val tools: Map<String, ToolPatch>? = null,
) {
    companion object {
        const val FORMAT = "eva"
        const val VERSION = 4
        const val OLDEST_SUPPORTED_VERSION = 1
    }
}

@Serializable data class ModelsPatch(
    val text: String? = null,
    val realtime: String? = null,
    val reasoningEffort: String? = null,
    val voiceReasoningEffort: String? = null,
)

@Serializable data class VoicePatch(
    val lookupRetries: Int? = null,
    val quietHangUpSeconds: Int? = null,
    /** Read only: [EvaConfigurationCodec.decode] moves it into the prompt's call slot. */
    val oneShotExternal: Boolean? = null,
    /** Action id to `never`, `after_reply`, or `immediately`, overriding what the action declares. */
    val endCallAfter: Map<String, String>? = null,
    val provider: String? = null,
    val grokModel: String? = null,
    val grokVoice: String? = null,
    val grokReasoningEffort: String? = null,
)

@Serializable data class AppearancePatch(
    val dynamicColor: Boolean? = null,
)

@Serializable data class CapabilitiesPatch(
    val screenControl: Boolean? = null,
    val deviceTask: DeviceTaskConfiguration? = null,
    val webResearch: WebResearchPatch? = null,
    val stallPeriodSeconds: Int? = null,
    val callAgent: CallAgentPatch? = null,
    /** The Twilio call route; its API key is the `provider/twilio-calls` credential, kept on each phone. */
    val twilioCalls: TwilioCallsConfiguration? = null,
)

/** Turn detection for the phone call agent; see [CallAgentTuning] for what the defaults were chosen from. */
@Serializable data class CallAgentPatch(
    val vadThreshold: Double? = null,
    val vadPrefixPaddingMillis: Int? = null,
    val vadSilenceMillis: Int? = null,
    val listenInByDefault: Boolean? = null,
    val whatsAppEnabled: Boolean? = null,
    val voice: String? = null,
) {
    init {
        materialize()
    }

    fun materialize(): CallAgentTuning {
        val defaults = CallAgentTuning()
        return try {
            CallAgentTuning(
                vadThreshold ?: defaults.vadThreshold,
                vadPrefixPaddingMillis ?: defaults.vadPrefixPaddingMillis,
                vadSilenceMillis ?: defaults.vadSilenceMillis,
                listenInByDefault ?: defaults.listenInByDefault,
                whatsAppEnabled ?: defaults.whatsAppEnabled,
                voice ?: defaults.voice,
            )
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("capabilities.callAgent: ${error.message}", error)
        }
    }
}

@Serializable data class WebResearchPatch(
    val enabled: Boolean? = null,
    val model: String? = null,
    val effort: String? = null,
    val timeoutSeconds: Int? = null,
) {
    init {
        materialize()
    }

    fun normalizationNotice(): String? =
        effort?.takeUnless { it in WebResearchConfiguration.EFFORTS }?.let {
            "Unsupported web research reasoning effort was replaced with low. Choose a supported effort in Web research settings or capabilities.webResearch.effort."
        }

    fun materialize(): WebResearchConfiguration {
        val defaults = WebResearchConfiguration()
        return WebResearchConfiguration(
            enabled ?: defaults.enabled,
            model ?: defaults.model,
            WebResearchConfiguration.normalizedEffort(effort ?: defaults.effort),
            timeoutSeconds ?: defaults.timeoutSeconds,
        )
    }
}

@Serializable data class MessagingPatch(
    val enabled: Boolean? = null,
    val replies: List<String>? = null,
    /** Service name to a linked messaging account reached through a bridge; the token stays on the device. */
    val bridges: Map<String, MessagingBridgeDefinition>? = null,
)

@Serializable
data class MessagingBridgeDefinition(
    val label: String,
    val origin: String,
)

@Serializable data class PromptPatch(
    val source: String? = null,
    val components: List<PromptComponent>? = null,
)

@Serializable
data class PackagesPatch(
    /** Version-1 single catalog, read so an older configuration still resolves. */
    val repository: String? = null,
    val repositories: List<String>? = null,
    @SerialName("bundledInstances") val legacyBundledInstances: Map<String, String>? = null,
    val installed: List<PortablePackage>? = null,
    val waitMillis: Map<String, Long>? = null,
    /** Version-1 per-package services, retained only for migration. */
    val services: List<HttpServiceBinding>? = null,
    val serviceBindings: List<PackageServiceBinding>? = null,
    val appliedDefaults: List<String>? = null,
    val autoEnabled: Map<String, Boolean>? = null,
    val revisions: Map<String, String>? = null,
)

@Serializable
data class PortablePackage(
    val instance: String,
    val source: String,
    val url: String,
    val document: String? = null,
    val revision: String? = null,
    val id: String? = null,
)

@Serializable
data class HttpServiceBinding(
    val packageInstance: String,
    val origin: String,
    val credential: String,
)

@Serializable data class ServicesPatch(
    val http: Map<String, HttpServiceDefinition>? = null,
)

@Serializable
data class HttpServiceDefinition(
    val origin: String,
    val credential: String? = null,
)

@Serializable
data class PackageServiceBinding(
    val packageInstance: String,
    val sourceOrigin: String,
    val service: String,
)

@Serializable data class ExtensionsPatch(
    val grants: List<PortableGrant>? = null,
)

@Serializable
data class PortableGrant(
    val instance: String,
    val identity: String,
    val digest: String,
    val mutations: List<String> = emptyList(),
)

@Serializable data class SpotifyPatch(
    val clientId: String? = null,
    val clearClientId: Boolean = false,
)

@Serializable data class CredentialsPatch(
    val required: List<SecretReference>? = null,
)

@Serializable
data class SecretReference(
    val id: String,
    val kind: String,
    val endpoint: String? = null,
    /** What a call keypad credential is, such as "Bank PIN"; only those carry one. */
    val label: String? = null,
)

@Serializable data class RememberedPatch(
    val chosenNumbers: Map<String, Long>? = null,
)

@Serializable data class DevicePatch(
    val authorizations: List<String>? = null,
)

@Serializable data class SkillsPatch(
    val installed: List<PortableSkill>? = null,
    /** Names of skills the user switched off. */
    val disabled: List<String>? = null,
)

/** A Codex-format skill kept as its exact files, so it moves between EVA and Codex unchanged. */
@Serializable
data class PortableSkill(
    /** The exact `SKILL.md` text. */
    val skill: String,
    /** The exact `agents/openai.yaml` text, when the skill has one. */
    val openai: String? = null,
    /** Where the skill was imported from; EVA records it but does not follow it. */
    val source: String? = null,
) {
    val name: String get() = Skill.parse(skill, openai).name
}

/** A skill folder in the configuration repository, read in place and never written by EVA. */
@Serializable
data class RepositorySkill(
    /** The folder, relative to the configuration root, such as `.agents/skills/journaling`. */
    val path: String,
    val skill: String,
    val openai: String? = null,
)

/** One capability's confirmation level and default arguments, keyed by capability ID under `tools`. */
@Serializable data class ToolPatch(
    val confirm: String? = null,
    val defaults: Map<String, String>? = null,
)

@Serializable data class DiagnosticsPatch(
    /** Adds speech, transcript-length, and other high-volume events to EVA's lifecycle trace. */
    val verboseLogging: Boolean? = null,
)

data class EvaConfiguration(
    val models: Models,
    val voice: Voice,
    val appearance: Appearance,
    val capabilities: Capabilities,
    val messaging: Messaging,
    val prompt: Prompt,
    val packages: Packages,
    val services: Services,
    val extensions: Extensions,
    val spotify: Spotify,
    val credentials: Credentials,
    val remembered: Remembered,
    val device: Device,
    val diagnostics: Diagnostics = Diagnostics(),
    val skills: Skills = Skills(),
    val wearGesture: WearGestureConfiguration = WearGestureConfiguration(),
    val tools: Map<String, ToolPatch> = emptyMap(),
) {
    data class Models(
        val text: String,
        val realtime: String,
        val reasoningEffort: String,
        val voiceReasoningEffort: String,
    )

    data class Voice(
        val lookupRetries: Int,
        /** Silence after a one-request call's action is reported before EVA hangs up; 0 never does. */
        val quietHangUpSeconds: Int = DEFAULT_QUIET_HANG_UP_SECONDS,
        /** Per-action overrides of whether a successful action ends the voice call. */
        val endCallAfter: Map<String, String> = emptyMap(),
        val provider: String = "openai",
        val grokModel: String = "grok-voice-3.0",
        val grokVoice: String = "eve",
        val grokReasoningEffort: String = "high",
    ) {
        init {
            require(provider in listOf("openai", "grok")) { "Unknown assistant voice provider: $provider" }
            GrokVoiceConfiguration(grokModel, grokVoice, grokReasoningEffort)
        }

        companion object {
            const val DEFAULT_QUIET_HANG_UP_SECONDS = 5
        }
    }

    data class Appearance(
        val dynamicColor: Boolean,
    )

    data class Capabilities(
        val screenControl: Boolean,
        val deviceTask: DeviceTaskConfiguration = DeviceTaskConfiguration(),
        val webResearch: WebResearchConfiguration = WebResearchConfiguration(),
        val stallPeriodSeconds: Int = 180,
        val callAgent: CallAgentTuning = CallAgentTuning(),
        val twilioCalls: TwilioCallsConfiguration? = null,
    )

    data class Messaging(
        val enabled: Boolean,
        val replies: List<String>,
        val bridges: Map<String, MessagingBridgeDefinition> = emptyMap(),
    )

    data class Prompt(
        val source: String,
        val components: List<PromptComponent>,
    )

    data class Packages(
        val repositories: List<String>,
        val installed: List<PortablePackage>,
        val waitMillis: Map<String, Long>,
        /** Version-1 per-package services that could not yet be migrated. */
        val services: List<HttpServiceBinding>,
        val serviceBindings: List<PackageServiceBinding> = emptyList(),
        val legacyBundledInstances: Map<String, String> = emptyMap(),
        /** Shipped default packages already installed once; EVA never reinstalls a default listed here. */
        val appliedDefaults: List<String> = emptyList(),
        /** Extensions a refresh may not enable on its own, recorded when the user turns one off. */
        val autoEnabled: Map<String, Boolean> = emptyMap(),
        val revisions: Map<String, String> = emptyMap(),
    )

    data class Services(
        val http: Map<String, HttpServiceDefinition>,
    )

    data class Extensions(
        val grants: List<PortableGrant>,
    )

    data class Spotify(
        val clientId: String?,
    )

    data class Credentials(
        val required: List<SecretReference>,
    )

    data class Remembered(
        val chosenNumbers: Map<String, Long>,
    )

    data class Device(
        val authorizations: List<String>,
    )

    data class Diagnostics(
        val verboseLogging: Boolean = false,
    )

    data class Skills(
        val installed: List<PortableSkill> = emptyList(),
        val disabled: List<String> = emptyList(),
        /** Skill folders found in the configuration repository; not written to `eva.yaml`. */
        val repository: List<RepositorySkill> = emptyList(),
        /** Why skill folders in the repository were not loaded. */
        val problems: List<String> = emptyList(),
    )
}

data class ResolvedConfiguration(
    val configuration: EvaConfiguration,
    val root: EvaConfigurationDocument,
    val included: EvaConfigurationDocument,
    val fingerprint: String,
    val rootFingerprint: String,
    val includedFingerprint: String,
    val rootText: String,
    val paths: Set<String>,
    val notices: List<String> = emptyList(),
)

fun interface ConfigurationReader {
    fun read(path: String): String?

    /** Names of the folders directly inside [path], or none when it is not a folder. */
    fun directories(path: String): List<String> = emptyList()
}

object EvaConfigurationCodec {
    const val FILE_NAME = "eva.yaml"
    const val MAX_FILE_BYTES = 4_194_304

    /** Where skill folders live in a configuration repository: Codex's repository location, then a plain one. */
    val SKILL_FOLDERS = listOf(".agents/skills", "skills")
    const val MAX_GRAPH_BYTES = 8_388_608
    private const val MAX_FILES = 32
    private const val MAX_DEPTH = 8

    private val yaml =
        Yaml(
            configuration =
                YamlConfiguration(
                    encodeDefaults = false,
                    multiLineStringStyle = MultiLineStringStyle.Literal,
                    singleLineStringStyle = SingleLineStringStyle.PlainExceptAmbiguous,
                    breakScalarsAt = 100,
                ),
        )

    fun encode(document: EvaConfigurationDocument): String =
        yaml.encodeToString(EvaConfigurationDocument.serializer(), canonical(document.withoutDeviceTaskLimits())).trimEnd() + "\n"

    fun decode(text: String): EvaConfigurationDocument {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_FILE_BYTES) { "Configuration file is too large." }
        val document =
            try {
                yaml.decodeFromString(EvaConfigurationDocument.serializer(), text)
            } catch (error: YamlException) {
                throw IllegalArgumentException("Line ${error.line}, column ${error.column}: ${error.message}", error)
            }
        require(document.format == EvaConfigurationDocument.FORMAT) { "This is not an EVA configuration file." }
        require(document.version in EvaConfigurationDocument.OLDEST_SUPPORTED_VERSION..EvaConfigurationDocument.VERSION) {
            "Unsupported EVA configuration version ${document.version}."
        }
        require(document.version < 3 || document.packages?.legacyBundledInstances == null) {
            "packages.bundledInstances was removed in EVA configuration version 3."
        }
        document.include.forEach(::validateInclude)
        require(document.include.distinct().size == document.include.size) { "An include is listed more than once." }
        return document.withCallModeInPrompt().withoutDeviceTaskLimits()
    }

    private fun EvaConfigurationDocument.withoutDeviceTaskLimits(): EvaConfigurationDocument {
        val task = capabilities?.deviceTask ?: return this
        return copy(
            capabilities =
                capabilities.copy(
                    deviceTask = task.withoutLegacyLimits(),
                ),
        )
    }

    /**
     * `voice.oneShotExternal: false` kept external launches open; the prompt's call slot now decides
     * every call, so the same file keeps calls open. A file without prompt components cannot say so.
     */
    private fun EvaConfigurationDocument.withCallModeInPrompt(): EvaConfigurationDocument {
        val oneShot = voice?.oneShotExternal ?: return this
        val components =
            prompt?.components?.let { components ->
                if (oneShot) {
                    components
                } else {
                    runCatching { PromptConfig(components).selectCallMode(VoiceCallMode.OPEN_CONVERSATION).components }
                        .getOrDefault(components)
                }
            }
        return copy(voice = voice.copy(oneShotExternal = null).nonEmpty(), prompt = prompt?.copy(components = components))
    }

    fun resolve(
        rootPath: String = FILE_NAME,
        reader: ConfigurationReader,
    ): ResolvedConfiguration {
        val visited = linkedSetOf<String>()
        val paths = linkedSetOf(rootPath)
        val digest = MessageDigest.getInstance("SHA-256")
        val includedDigest = MessageDigest.getInstance("SHA-256")
        var files = 0
        var totalBytes = 0

        fun load(
            path: String,
            depth: Int,
        ): EvaConfigurationDocument {
            require(depth <= MAX_DEPTH) { "Configuration includes are nested too deeply." }
            require(visited.add(path)) { "Configuration include cycle at $path." }
            paths += path
            require(++files <= MAX_FILES) { "Configuration includes too many files." }
            val text = requireNotNull(reader.read(path)) { "Configuration include $path was not found." }
            totalBytes += text.toByteArray(Charsets.UTF_8).size
            require(totalBytes <= MAX_GRAPH_BYTES) { "Configuration include graph is too large." }
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(byteArrayOf(0))
            digest.update(text.toByteArray(Charsets.UTF_8))
            includedDigest.update(path.toByteArray(Charsets.UTF_8))
            includedDigest.update(byteArrayOf(0))
            includedDigest.update(text.toByteArray(Charsets.UTF_8))
            val document = decode(text)
            var merged = EvaConfigurationDocument()
            document.include.forEach { child -> merged = merge(merged, load(resolvePath(path, child), depth + 1)) }
            visited.remove(path)
            return merge(merged, document.copy(include = emptyList()))
        }

        val rootText = requireNotNull(reader.read(rootPath)) { "Configuration file $rootPath was not found." }
        totalBytes += rootText.toByteArray(Charsets.UTF_8).size
        require(totalBytes <= MAX_GRAPH_BYTES) { "Configuration include graph is too large." }
        val root = decode(rootText)
        val included =
            root.include.fold(EvaConfigurationDocument()) { result, child ->
                merge(result, load(resolvePath(rootPath, child), 1))
            }
        digest.update(rootPath.toByteArray(Charsets.UTF_8))
        digest.update(byteArrayOf(0))
        digest.update(rootText.toByteArray(Charsets.UTF_8))
        val folder = rootPath.substringBeforeLast('/', "")
        val skillFolders =
            SKILL_FOLDERS.flatMap { parent ->
                val directory = if (folder.isEmpty()) parent else "$folder/$parent"
                reader.directories(directory).sorted().mapNotNull { name ->
                    val path = "$directory/$name"
                    val skill = reader.read("$path/SKILL.md") ?: return@mapNotNull null
                    val openai = reader.read("$path/agents/openai.yaml")
                    listOfNotNull("$path/SKILL.md" to skill, openai?.let { "$path/agents/openai.yaml" to it }).forEach { (file, text) ->
                        totalBytes += text.toByteArray(Charsets.UTF_8).size
                        require(totalBytes <= MAX_GRAPH_BYTES) { "Configuration and its skill folders are too large." }
                        listOf(digest, includedDigest).forEach {
                            it.update(file.toByteArray(Charsets.UTF_8))
                            it.update(byteArrayOf(0))
                            it.update(text.toByteArray(Charsets.UTF_8))
                        }
                    }
                    RepositorySkill(if (folder.isEmpty()) path else path.removePrefix("$folder/"), skill, openai)
                }
            }
        val merged = merge(included, root.copy(include = emptyList()))
        val resolved = merged.materialize().validated().withRepositorySkills(skillFolders)
        return ResolvedConfiguration(
            resolved,
            root,
            included,
            digest.digest().hex(),
            fingerprint(rootText),
            includedDigest.digest().hex(),
            rootText,
            paths.toSet(),
            listOfNotNull(merged.capabilities?.webResearch?.normalizationNotice()) + resolved.skills.problems,
        )
    }

    /**
     * A broken or duplicate skill folder is reported and skipped rather than failing the whole
     * configuration, so one bad file in the repository does not stop everything else from loading.
     */
    private fun EvaConfiguration.withRepositorySkills(found: List<RepositorySkill>): EvaConfiguration {
        val names = skills.installed.map { it.name }.toMutableSet()
        val problems = mutableListOf<String>()
        val loaded =
            found.filter { folder ->
                val name =
                    runCatching { Skill.parse(folder.skill, folder.openai).name }
                        .getOrElse { failure ->
                            problems += "Skill folder ${folder.path} was not loaded: ${failure.message}"
                            return@filter false
                        }
                names.add(name).also { added ->
                    if (!added) problems += "Skill folder ${folder.path} was not loaded: another skill is already named $name."
                }
            }
        return copy(skills = skills.copy(repository = loaded, problems = problems))
    }

    fun resolve(reader: ConfigurationReader): ResolvedConfiguration = resolve(FILE_NAME, reader)

    fun complete(configuration: EvaConfiguration): EvaConfigurationDocument = diff(configuration, null)

    /** [configuration] as it reads back once written: collections in file order and values validated. */
    fun normalized(configuration: EvaConfiguration): EvaConfiguration =
        merge(EvaConfigurationDocument(), canonical(complete(configuration))).materialize().validated()

    fun overrides(
        configuration: EvaConfiguration,
        included: EvaConfigurationDocument,
        include: List<String>,
    ): EvaConfigurationDocument = diff(configuration, included).copy(include = include)

    private fun diff(
        current: EvaConfiguration,
        base: EvaConfigurationDocument?,
    ) = EvaConfigurationDocument(
        wearGesture = WearGesturePatch.diff(current.wearGesture, base?.wearGesture),
        tools = current.tools.takeIf { it != base?.tools.orEmpty() },
        models =
            ModelsPatch(
                current.models.text.takeIf { it != base?.models?.text },
                current.models.realtime.takeIf { it != base?.models?.realtime },
                current.models.reasoningEffort.takeIf { it != base?.models?.reasoningEffort },
                current.models.voiceReasoningEffort.takeIf { it != base?.models?.voiceReasoningEffort },
            ).nonEmpty(),
        voice =
            VoicePatch(
                current.voice.lookupRetries.takeIf { it != base?.voice?.lookupRetries },
                current.voice.quietHangUpSeconds.takeIf { it != base?.voice?.quietHangUpSeconds },
                endCallAfter = current.voice.endCallAfter.takeIf { it != base?.voice?.endCallAfter.orEmpty() },
                provider = current.voice.provider.takeIf { it != base?.voice?.provider },
                grokModel = current.voice.grokModel.takeIf { it != base?.voice?.grokModel },
                grokVoice = current.voice.grokVoice.takeIf { it != base?.voice?.grokVoice },
                grokReasoningEffort = current.voice.grokReasoningEffort.takeIf { it != base?.voice?.grokReasoningEffort },
            ).nonEmpty(),
        appearance = AppearancePatch(current.appearance.dynamicColor.takeIf { it != base?.appearance?.dynamicColor }).nonEmpty(),
        capabilities =
            CapabilitiesPatch(
                current.capabilities.screenControl.takeIf { it != base?.capabilities?.screenControl },
                current.capabilities.deviceTask.takeIf {
                    it !=
                        base?.capabilities?.deviceTask
                },
                WebResearchPatch(
                    current.capabilities.webResearch.enabled
                        .takeIf { it != base?.capabilities?.webResearch?.enabled },
                    current.capabilities.webResearch.model
                        .takeIf { it != base?.capabilities?.webResearch?.model },
                    current.capabilities.webResearch.effort
                        .takeIf { it != base?.capabilities?.webResearch?.effort },
                    current.capabilities.webResearch.timeoutSeconds
                        .takeIf { it != base?.capabilities?.webResearch?.timeoutSeconds },
                ).nonEmpty(),
                current.capabilities.stallPeriodSeconds.takeIf { it != base?.capabilities?.stallPeriodSeconds },
                CallAgentPatch(
                    current.capabilities.callAgent.vadThreshold
                        .takeIf { it != base?.capabilities?.callAgent?.vadThreshold },
                    current.capabilities.callAgent.vadPrefixPaddingMillis
                        .takeIf { it != base?.capabilities?.callAgent?.vadPrefixPaddingMillis },
                    current.capabilities.callAgent.vadSilenceMillis
                        .takeIf { it != base?.capabilities?.callAgent?.vadSilenceMillis },
                    current.capabilities.callAgent.listenInByDefault
                        .takeIf { it != base?.capabilities?.callAgent?.listenInByDefault },
                    current.capabilities.callAgent.whatsAppEnabled
                        .takeIf { it != base?.capabilities?.callAgent?.whatsAppEnabled },
                    current.capabilities.callAgent.voice
                        .takeIf { it != base?.capabilities?.callAgent?.voice },
                ).nonEmpty(),
                current.capabilities.twilioCalls.takeIf { it != base?.capabilities?.twilioCalls },
            ).nonEmpty(),
        messaging =
            MessagingPatch(
                current.messaging.enabled.takeIf { it != base?.messaging?.enabled },
                current.messaging.replies.takeIf { it != base?.messaging?.replies },
                current.messaging.bridges.takeIf { it != base?.messaging?.bridges.orEmpty() },
            ).nonEmpty(),
        prompt =
            PromptPatch(
                current.prompt.source.takeIf { it != base?.prompt?.source },
                current.prompt.components.takeIf { it != base?.prompt?.components },
            ).nonEmpty(),
        packages =
            PackagesPatch(
                null,
                current.packages.repositories.takeIf { it != base?.packages?.repositories },
                null,
                current.packages.installed.takeIf { it != base?.packages?.installed },
                current.packages.waitMillis.takeIf { it != base?.packages?.waitMillis },
                current.packages.services.takeIf { it != base?.packages?.services },
                current.packages.serviceBindings.takeIf { it != base?.packages?.serviceBindings },
                current.packages.appliedDefaults.takeIf { it != base?.packages?.appliedDefaults },
                current.packages.autoEnabled.takeIf { it != base?.packages?.autoEnabled },
                current.packages.revisions.takeIf { it != base?.packages?.revisions.orEmpty() },
            ).nonEmpty(),
        services = ServicesPatch(current.services.http.takeIf { it != base?.services?.http }).nonEmpty(),
        extensions = ExtensionsPatch(current.extensions.grants.takeIf { it != base?.extensions?.grants }).nonEmpty(),
        spotify =
            when {
                current.spotify.clientId == base?.spotify?.clientId && base?.spotify?.clearClientId != true -> null
                current.spotify.clientId == null -> SpotifyPatch(clearClientId = true)
                else -> SpotifyPatch(clientId = current.spotify.clientId)
            },
        credentials = CredentialsPatch(current.credentials.required.takeIf { it != base?.credentials?.required }).nonEmpty(),
        remembered = RememberedPatch(current.remembered.chosenNumbers.takeIf { it != base?.remembered?.chosenNumbers }).nonEmpty(),
        device = DevicePatch(current.device.authorizations.takeIf { it != base?.device?.authorizations }).nonEmpty(),
        diagnostics =
            DiagnosticsPatch(current.diagnostics.verboseLogging.takeIf { it != (base?.diagnostics?.verboseLogging ?: false) }).nonEmpty(),
        skills =
            SkillsPatch(
                current.skills.installed.takeIf { it != base?.skills?.installed.orEmpty() },
                current.skills.disabled.takeIf { it != base?.skills?.disabled.orEmpty() },
            ).nonEmpty(),
    )

    private fun EvaConfigurationDocument.materialize(): EvaConfiguration =
        EvaConfiguration(
            wearGesture = wearGesture?.materialize() ?: WearGestureConfiguration(),
            tools = tools.orEmpty(),
            models =
                EvaConfiguration.Models(
                    requireNotNull(models?.text) { "models.text is missing." },
                    requireNotNull(models?.realtime) { "models.realtime is missing." },
                    requireNotNull(models?.reasoningEffort) { "models.reasoningEffort is missing." },
                    // Documents written before the speech leg had its own effort still load.
                    models?.voiceReasoningEffort ?: OpenAiModels.VOICE_REASONING_EFFORT,
                ),
            voice =
                EvaConfiguration.Voice(
                    requireNotNull(voice?.lookupRetries) { "voice.lookupRetries is missing." },
                    // Documents written before the quiet-line backstop was configurable still load.
                    voice.quietHangUpSeconds ?: EvaConfiguration.Voice.DEFAULT_QUIET_HANG_UP_SECONDS,
                    voice.endCallAfter.orEmpty(),
                    voice.provider ?: "openai",
                    voice.grokModel ?: "grok-voice-3.0",
                    voice.grokVoice ?: "eve",
                    voice.grokReasoningEffort ?: "high",
                ),
            appearance = EvaConfiguration.Appearance(requireNotNull(appearance?.dynamicColor) { "appearance.dynamicColor is missing." }),
            capabilities =
                EvaConfiguration.Capabilities(
                    requireNotNull(capabilities?.screenControl) { "capabilities.screenControl is missing." },
                    capabilities?.deviceTask ?: DeviceTaskConfiguration(),
                    capabilities?.webResearch?.materialize() ?: WebResearchConfiguration(),
                    capabilities?.stallPeriodSeconds ?: 180,
                    capabilities?.callAgent?.materialize() ?: CallAgentTuning(),
                    capabilities?.twilioCalls,
                ),
            messaging =
                EvaConfiguration.Messaging(
                    requireNotNull(messaging?.enabled) { "messaging.enabled is missing." },
                    requireNotNull(messaging?.replies) { "messaging.replies is missing." },
                    messaging?.bridges.orEmpty(),
                ),
            prompt =
                EvaConfiguration.Prompt(
                    requireNotNull(prompt?.source) { "prompt.source is missing." },
                    requireNotNull(prompt?.components) { "prompt.components is missing." },
                ),
            packages =
                EvaConfiguration.Packages(
                    requireNotNull(packages?.repositories ?: packages?.repository?.let(::listOf)) {
                        "packages.repositories is missing."
                    },
                    requireNotNull(packages?.installed) { "packages.installed is missing." },
                    requireNotNull(packages?.waitMillis) { "packages.waitMillis is missing." },
                    packages?.services.orEmpty(),
                    packages?.serviceBindings.orEmpty(),
                    packages?.legacyBundledInstances.orEmpty(),
                    packages?.appliedDefaults.orEmpty(),
                    packages?.autoEnabled.orEmpty(),
                    packages?.revisions.orEmpty(),
                ),
            services = EvaConfiguration.Services(services?.http.orEmpty()),
            extensions =
                EvaConfiguration.Extensions(requireNotNull(extensions?.grants) { "extensions.grants is missing." }),
            spotify = EvaConfiguration.Spotify(if (spotify?.clearClientId == true) null else spotify?.clientId),
            credentials =
                EvaConfiguration.Credentials(requireNotNull(credentials?.required) { "credentials.required is missing." }),
            remembered =
                EvaConfiguration.Remembered(requireNotNull(remembered?.chosenNumbers) { "remembered.chosenNumbers is missing." }),
            device =
                EvaConfiguration.Device(requireNotNull(device?.authorizations) { "device.authorizations is missing." }),
            diagnostics = EvaConfiguration.Diagnostics(diagnostics?.verboseLogging ?: false),
            skills = EvaConfiguration.Skills(skills?.installed.orEmpty(), skills?.disabled.orEmpty()),
        )

    private fun EvaConfiguration.validated(): EvaConfiguration {
        models.text.modelName()
        models.realtime.modelName()
        require(models.reasoningEffort in OpenAiModels.TEXT_REASONING_EFFORTS) { "Unknown text reasoning effort." }
        require(models.voiceReasoningEffort in OpenAiModels.VOICE_REASONING_EFFORTS) { "Unknown voice reasoning effort." }
        require(voice.lookupRetries in 0..10) { "voice.lookupRetries must be between 0 and 10." }
        require(capabilities.stallPeriodSeconds > 0) { "capabilities.stallPeriodSeconds must be positive." }
        require(voice.quietHangUpSeconds in 0..60) { "voice.quietHangUpSeconds must be between 0 and 60." }
        CallEnding.checkOverrides(voice.endCallAfter.keys)
        require(voice.endCallAfter.values.all { CallEnding.of(it) != null }) {
            "voice.endCallAfter values must be never, after_reply, or immediately."
        }
        require(messaging.replies.size <= 100) { "At most 100 messaging reply identities may be configured." }
        require(messaging.replies.distinct().size == messaging.replies.size) { "Duplicate messaging reply identity." }
        messaging.replies.forEach { require(MESSAGING_IDENTITY.matches(it)) { "Invalid messaging reply identity." } }
        require(messaging.bridges.size <= MAX_MESSAGING_BRIDGES) { "At most $MAX_MESSAGING_BRIDGES messaging bridges may be configured." }
        messaging.bridges.forEach { (name, bridge) ->
            require(SERVICE_NAME.matches(name) && name !in RESERVED_MESSAGING_SERVICES) { "Invalid messaging bridge service name." }
            require(bridge.label.isNotBlank() && bridge.label.length <= 100 && bridge.label.none(Char::isISOControl)) {
                "Invalid messaging bridge label."
            }
            bridge.origin.httpsOrigin()
            require(credentials.required.any { it.id == messagingSecretId(name) && it.endpoint == bridge.origin }) {
                "Messaging bridge credential requirement is missing or has a different origin."
            }
        }
        prompt.source.https("prompt.source")
        PromptConfig(prompt.components).validated(PromptDefaults.VARIABLES)
        require(packages.repositories.isNotEmpty()) { "packages.repositories must name at least one catalog." }
        require(packages.repositories.size <= 32) { "At most 32 extension repositories may be configured." }
        require(packages.repositories.distinct().size == packages.repositories.size) { "Duplicate extension repository." }
        packages.repositories.forEach { it.https("packages.repositories") }
        packages.legacyBundledInstances.forEach { (name, id) ->
            require(name.matches(Regex("[A-Za-z0-9._-]{1,200}"))) { "Invalid bundled package name." }
            id.uuid("bundled package")
        }
        require(
            packages.legacyBundledInstances.values
                .distinct()
                .size == packages.legacyBundledInstances.size,
        ) { "Duplicate bundled package instance." }
        require(packages.appliedDefaults.distinct().size == packages.appliedDefaults.size) { "Duplicate applied default package." }
        packages.appliedDefaults.forEach { require(it.matches(Regex("[A-Za-z0-9._-]{1,128}"))) { "Invalid applied default package." } }
        packages.revisions.forEach { (source, revision) ->
            PluginRepository.catalogSource(source)
            PluginRepository.validateReference("packages/validation.json", revision)
        }
        require(packages.installed.size <= 64) { "At most 64 packages may be installed." }
        packages.installed.forEach { item ->
            item.instance.uuid("package")
            require(item.source.length in 1..2048 && item.url.length in 1..2048)
            if (item.document != null) {
                require(item.revision == null) { "An inline extension cannot also name a revision." }
                PackageCodec.decode(item.document)
            } else {
                PluginRepository.catalogSource(item.source)
                PluginRepository.validateReference(
                    item.url,
                    requireNotNull(item.revision ?: packages.revisions[item.source]) {
                        "Extension ${item.url} needs a pinned repository revision."
                    },
                )
                require(!item.id.isNullOrBlank()) { "A referenced extension must name its package id." }
            }
        }
        require(
            packages.installed
                .map { it.instance }
                .distinct()
                .size == packages.installed.size,
        ) { "Duplicate package instance." }
        val packageIds = packages.legacyBundledInstances.values.toSet() + packages.installed.map { it.instance }
        packages.waitMillis.forEach { (id, millis) ->
            require(id in setOf("voice", "typed") || id in packageIds) { "Wait budget names an unknown package." }
            require(millis in 1_000..60_000) { "Wait budgets must be 1–60 seconds." }
        }
        packages.services.forEach { service ->
            require(service.packageInstance in packageIds) { "HTTP service names an unknown package." }
            service.origin.httpsOrigin()
            require(
                service.credential == packageSecretId(service.packageInstance),
            ) { "Package credential reference is not scoped to its instance." }
        }
        require(
            packages.services
                .map { it.packageInstance }
                .distinct()
                .size == packages.services.size,
        ) { "Duplicate HTTP service binding." }
        services.http.forEach { (name, service) ->
            require(SERVICE_NAME.matches(name)) { "Invalid HTTP service name." }
            service.origin.httpsOrigin()
            require(service.credential == null || service.credential in setOf(serviceSecretId(name), serviceSecretId(name, "bearer"))) {
                "HTTP service credential reference is not scoped to its service."
            }
        }
        packages.serviceBindings.forEach { binding ->
            require(binding.packageInstance in packageIds) { "HTTP service binding names an unknown package." }
            binding.sourceOrigin.httpsOrigin()
            require(binding.service in services.http) { "HTTP service binding names an unknown service." }
        }
        require(
            packages.serviceBindings
                .map { it.packageInstance to it.sourceOrigin }
                .distinct()
                .size == packages.serviceBindings.size,
        ) { "Duplicate package HTTP origin binding." }
        require(packages.serviceBindings.map { it.service }.toSet() == services.http.keys) {
            "Every HTTP service must be used by a package binding."
        }
        val installedDefinitions =
            packages.installed
                .mapNotNull { item ->
                    item.document?.let { item.instance to PackageCodec.decode(it) }
                }.toMap()
        packages.serviceBindings.forEach { binding ->
            installedDefinitions[binding.packageInstance]?.let { definition ->
                require(definition.httpOrigins().contains(binding.sourceOrigin)) {
                    "HTTP service binding names an origin not declared by its package."
                }
                if (definition.httpBindings().any { it.origin == binding.sourceOrigin && it.credential != null }) {
                    require(services.http.getValue(binding.service).credential != null) {
                        "A credential-requiring package origin must use a service with a credential reference."
                    }
                    require(
                        definition.httpBindings().filter { it.origin == binding.sourceOrigin && it.credential != null }.all {
                            it.credentialScheme ==
                                services.http
                                    .getValue(binding.service)
                                    .credential
                                    ?.substringAfterLast("/")
                        },
                    ) { "Service credential scheme does not match the package." }
                }
            }
        }
        extensions.grants.forEach { grant ->
            require(grant.instance.length in 1..500 && grant.identity.length in 1..256 && grant.digest.length == 64)
            require(grant.mutations.distinct().size == grant.mutations.size)
        }
        require(
            extensions.grants
                .map { it.instance }
                .distinct()
                .size == extensions.grants.size,
        ) { "Duplicate extension grant." }
        spotify.clientId?.let {
            require(
                it.isNotBlank() && it.length <= 256 && it.none(Char::isWhitespace),
            ) { "Invalid Spotify client ID." }
        }
        credentials.required.forEach { reference ->
            val expectedKind =
                PROVIDER_SECRETS[reference.id]
                    ?: "portal-bearer".takeIf { reference.id == "device/portal" }
                    ?: CALL_CREDENTIAL_KIND.takeIf { reference.id.startsWith(CALL_SECRET_PREFIX) }
                    ?: EXTENSION_CREDENTIAL_KIND.takeIf { reference.id.startsWith(EXTENSION_SECRET_PREFIX) }
                    ?: ("http-" + reference.id.substringAfterLast("/")).takeIf {
                        SERVICE_SECRET.matches(reference.id) ||
                            PACKAGE_SECRET.matches(reference.id) ||
                            MESSAGING_SECRET.matches(reference.id)
                    }
            require(expectedKind != null) { "Unknown or unscoped secret reference." }
            require(reference.kind == expectedKind) { "Secret reference kind does not match its scope." }
            require((reference.label != null) == (expectedKind == CALL_CREDENTIAL_KIND)) {
                "Only call keypad credentials take a label, and each needs one."
            }
            when {
                expectedKind == CALL_CREDENTIAL_KIND -> {
                    require(isCallCredentialReference(reference.id.removePrefix(CALL_SECRET_PREFIX))) {
                        "Invalid call credential reference ${reference.id}."
                    }
                    require(isCallCredentialLabel(reference.label!!)) { "Invalid label for call credential ${reference.id}." }
                    require(reference.endpoint == null) { "A call credential does not use an endpoint." }
                }

                expectedKind == EXTENSION_CREDENTIAL_KIND -> {
                    require(isExtensionSecretId(reference.id)) { "Invalid extension credential reference ${reference.id}." }
                    require(reference.endpoint == null) { "An extension credential does not use an endpoint." }
                }

                reference.id == "device/portal" -> {
                    require(reference.endpoint == "http://127.0.0.1:${capabilities.deviceTask.portalPort}") {
                        "Portal credential endpoint must match the configured local port."
                    }
                }

                reference.id == BROKER_SECRET -> {
                    requireNotNull(
                        reference.endpoint,
                    ) { "Broker credential requires its endpoint." }.websocketEndpoint()
                }

                reference.id in PROVIDER_SECRETS -> {
                    require(
                        reference.endpoint == null,
                    ) { "This provider credential does not use an endpoint." }
                }

                else -> {
                    requireNotNull(reference.endpoint) { "HTTP credential requires its service origin." }.httpsOrigin()
                }
            }
        }
        require(
            credentials.required
                .map { it.id }
                .distinct()
                .size == credentials.required.size,
        ) { "Duplicate secret reference." }
        packages.services.forEach { service ->
            require(credentials.required.any { it.id == service.credential && it.endpoint == service.origin }) {
                "HTTP service credential requirement is missing or has a different origin."
            }
        }
        services.http.forEach { (_, service) ->
            service.credential?.let { credential ->
                require(credentials.required.any { it.id == credential && it.endpoint == service.origin }) {
                    "HTTP service credential requirement is missing or has a different origin."
                }
            }
        }
        val declaredCredentials =
            services.http.values
                .mapNotNull { it.credential }
                .toSet() + packages.services.map { it.credential }.toSet()
        credentials.required.filter { SERVICE_SECRET.matches(it.id) || PACKAGE_SECRET.matches(it.id) }.forEach { reference ->
            require(reference.id in declaredCredentials) { "HTTP credential requirement does not belong to a declared service." }
        }
        require((capabilities.twilioCalls != null) == credentials.required.any { it.id == TWILIO_CALLS_SECRET }) {
            "capabilities.twilioCalls and its $TWILIO_CALLS_SECRET credential requirement must be configured together."
        }
        credentials.required.filter { MESSAGING_SECRET.matches(it.id) }.forEach { reference ->
            require(reference.id in messaging.bridges.keys.map(::messagingSecretId)) {
                "Messaging credential requirement does not belong to a configured bridge."
            }
        }
        require(remembered.chosenNumbers.size <= 500)
        require(remembered.chosenNumbers.values.all { it >= 0 }) { "Invalid remembered number choice." }
        require(device.authorizations.all { it in DEVICE_AUTHORIZATIONS }) { "Unknown device authorization." }
        require(device.authorizations.distinct().size == device.authorizations.size) { "Duplicate device authorization." }
        val skillNames =
            skills.installed.map { item ->
                try {
                    item.source?.https("skills.installed source")
                    Skill.parse(item.skill, item.openai).name
                } catch (failure: IllegalArgumentException) {
                    throw IllegalArgumentException("A skill in skills.installed is invalid: ${failure.message}", failure)
                }
            }
        require(skillNames.distinct().size == skillNames.size) { "Two installed skills share a name." }
        require(skills.disabled.all(Skill::isName)) { "skills.disabled lists an invalid skill name." }
        require(skills.disabled.distinct().size == skills.disabled.size) { "Duplicate disabled skill." }
        require(tools.size <= MAX_TOOL_ENTRIES) { "At most $MAX_TOOL_ENTRIES tools may be configured." }
        tools.forEach { (id, tool) ->
            require(id.isNotBlank() && id.length <= 200 && id.none(Char::isWhitespace)) { "Invalid capability ID in tools." }
            tool.confirm?.let {
                require(ConfirmLevel.of(it) != null) { "tools.$id.confirm must be never, unresolved, or always." }
            }
            require(tool.defaults.orEmpty().size <= 64) { "tools.$id.defaults lists at most 64 parameters." }
            tool.defaults.orEmpty().forEach { (name, value) ->
                require(TOOL_PARAMETER.matches(name)) { "tools.$id.defaults names an invalid parameter: $name." }
                require(value.length <= 65_536) { "tools.$id.defaults.$name is too long." }
            }
        }
        return copy(
            tools = tools.mapValues { (_, tool) -> tool.copy(defaults = tool.defaults?.toSortedMap()) }.toSortedMap(),
            voice = voice.copy(endCallAfter = voice.endCallAfter.toSortedMap()),
            packages =
                packages.copy(
                    revisions = packages.revisions.toSortedMap(),
                    installed = packages.installed.sortedBy { it.instance },
                    waitMillis = packages.waitMillis.toSortedMap(),
                    services = packages.services.sortedBy { it.packageInstance },
                    serviceBindings = packages.serviceBindings.sortedWith(compareBy({ it.packageInstance }, { it.sourceOrigin })),
                    legacyBundledInstances = packages.legacyBundledInstances.toSortedMap(),
                    appliedDefaults = packages.appliedDefaults.sorted(),
                ),
            services = services.copy(http = services.http.toSortedMap()),
            extensions =
                extensions.copy(
                    grants = extensions.grants.sortedBy { it.instance }.map { it.copy(mutations = it.mutations.sorted()) },
                ),
            messaging = messaging.copy(replies = messaging.replies.sorted(), bridges = messaging.bridges.toSortedMap()),
            credentials = credentials.copy(required = credentials.required.sortedBy { it.id }),
            // Numbers remembered before they were kept whole cannot be recovered, so they are dropped.
            remembered = remembered.copy(chosenNumbers = remembered.chosenNumbers.filterKeys(PhoneNumberKey.E164::matches).toSortedMap()),
            device = device.copy(authorizations = device.authorizations.sorted()),
            skills = skills.copy(installed = skills.installed.sortedBy { it.name }, disabled = skills.disabled.sorted()),
        )
    }

    private fun canonical(document: EvaConfigurationDocument) =
        document.copy(
            voice = document.voice?.copy(endCallAfter = document.voice.endCallAfter?.toSortedMap()),
            packages =
                document.packages?.copy(
                    legacyBundledInstances = document.packages.legacyBundledInstances?.toSortedMap(),
                    revisions = document.packages.revisions?.toSortedMap(),
                    installed = document.packages.installed?.sortedBy { it.instance },
                    waitMillis = document.packages.waitMillis?.toSortedMap(),
                    services = document.packages.services?.sortedBy { it.packageInstance },
                    serviceBindings =
                        document.packages.serviceBindings?.sortedWith(compareBy({ it.packageInstance }, { it.sourceOrigin })),
                    appliedDefaults = document.packages.appliedDefaults?.sorted(),
                ),
            services = document.services?.copy(http = document.services.http?.toSortedMap()),
            extensions =
                document.extensions?.copy(
                    grants =
                        document.extensions.grants
                            ?.sortedBy { it.instance }
                            ?.map { it.copy(mutations = it.mutations.sorted()) },
                ),
            messaging =
                document.messaging?.copy(
                    replies = document.messaging.replies?.sorted(),
                    bridges = document.messaging.bridges?.toSortedMap(),
                ),
            credentials = document.credentials?.copy(required = document.credentials.required?.sortedBy { it.id }),
            remembered = document.remembered?.copy(chosenNumbers = document.remembered.chosenNumbers?.toSortedMap()),
            device = document.device?.copy(authorizations = document.device.authorizations?.sorted()),
            tools = document.tools?.mapValues { (_, tool) -> tool.copy(defaults = tool.defaults?.toSortedMap()) }?.toSortedMap(),
            skills =
                document.skills?.copy(
                    installed = document.skills.installed?.sortedBy { it.name },
                    disabled = document.skills.disabled?.sorted(),
                ),
        )

    private fun merge(
        base: EvaConfigurationDocument,
        override: EvaConfigurationDocument,
    ) = EvaConfigurationDocument(
        wearGesture = override.wearGesture?.over(base.wearGesture) ?: base.wearGesture,
        tools = override.tools ?: base.tools,
        models =
            ModelsPatch(
                override.models?.text ?: base.models?.text,
                override.models?.realtime ?: base.models?.realtime,
                override.models?.reasoningEffort ?: base.models?.reasoningEffort,
                override.models?.voiceReasoningEffort ?: base.models?.voiceReasoningEffort,
            ).nonEmpty(),
        voice =
            VoicePatch(
                override.voice?.lookupRetries ?: base.voice?.lookupRetries,
                override.voice?.quietHangUpSeconds ?: base.voice?.quietHangUpSeconds,
                endCallAfter = override.voice?.endCallAfter ?: base.voice?.endCallAfter,
                provider = override.voice?.provider ?: base.voice?.provider,
                grokModel = override.voice?.grokModel ?: base.voice?.grokModel,
                grokVoice = override.voice?.grokVoice ?: base.voice?.grokVoice,
                grokReasoningEffort = override.voice?.grokReasoningEffort ?: base.voice?.grokReasoningEffort,
            ).nonEmpty(),
        appearance = AppearancePatch(override.appearance?.dynamicColor ?: base.appearance?.dynamicColor).nonEmpty(),
        capabilities =
            CapabilitiesPatch(
                override.capabilities?.screenControl ?: base.capabilities?.screenControl,
                override.capabilities?.deviceTask ?: base.capabilities?.deviceTask,
                WebResearchPatch(
                    override.capabilities?.webResearch?.enabled ?: base.capabilities?.webResearch?.enabled,
                    override.capabilities?.webResearch?.model ?: base.capabilities?.webResearch?.model,
                    override.capabilities?.webResearch?.effort ?: base.capabilities?.webResearch?.effort,
                    override.capabilities?.webResearch?.timeoutSeconds ?: base.capabilities?.webResearch?.timeoutSeconds,
                ).nonEmpty(),
                override.capabilities?.stallPeriodSeconds ?: base.capabilities?.stallPeriodSeconds,
                CallAgentPatch(
                    override.capabilities?.callAgent?.vadThreshold ?: base.capabilities?.callAgent?.vadThreshold,
                    override.capabilities?.callAgent?.vadPrefixPaddingMillis ?: base.capabilities?.callAgent?.vadPrefixPaddingMillis,
                    override.capabilities?.callAgent?.vadSilenceMillis ?: base.capabilities?.callAgent?.vadSilenceMillis,
                    override.capabilities?.callAgent?.listenInByDefault ?: base.capabilities?.callAgent?.listenInByDefault,
                    override.capabilities?.callAgent?.whatsAppEnabled ?: base.capabilities?.callAgent?.whatsAppEnabled,
                    override.capabilities?.callAgent?.voice ?: base.capabilities?.callAgent?.voice,
                ).nonEmpty(),
                override.capabilities?.twilioCalls ?: base.capabilities?.twilioCalls,
            ).nonEmpty(),
        messaging =
            MessagingPatch(
                override.messaging?.enabled ?: base.messaging?.enabled,
                override.messaging?.replies ?: base.messaging?.replies,
                override.messaging?.bridges ?: base.messaging?.bridges,
            ).nonEmpty(),
        prompt =
            PromptPatch(
                override.prompt?.source ?: base.prompt?.source,
                override.prompt?.components ?: base.prompt?.components,
            ).nonEmpty(),
        packages =
            PackagesPatch(
                override.packages?.repository ?: base.packages?.repository,
                override.packages?.repositories ?: base.packages?.repositories,
                override.packages?.legacyBundledInstances ?: base.packages?.legacyBundledInstances,
                override.packages?.installed ?: base.packages?.installed,
                override.packages?.waitMillis ?: base.packages?.waitMillis,
                override.packages?.services ?: base.packages?.services,
                override.packages?.serviceBindings ?: base.packages?.serviceBindings,
                override.packages?.appliedDefaults ?: base.packages?.appliedDefaults,
                override.packages?.autoEnabled ?: base.packages?.autoEnabled,
                override.packages?.revisions ?: base.packages?.revisions,
            ).nonEmpty(),
        services = ServicesPatch(override.services?.http ?: base.services?.http).nonEmpty(),
        extensions = ExtensionsPatch(override.extensions?.grants ?: base.extensions?.grants).nonEmpty(),
        spotify =
            when {
                override.spotify?.clearClientId == true -> SpotifyPatch(clearClientId = true)
                override.spotify?.clientId != null -> override.spotify
                else -> base.spotify
            },
        credentials = CredentialsPatch(override.credentials?.required ?: base.credentials?.required).nonEmpty(),
        remembered = RememberedPatch(override.remembered?.chosenNumbers ?: base.remembered?.chosenNumbers).nonEmpty(),
        device = DevicePatch(override.device?.authorizations ?: base.device?.authorizations).nonEmpty(),
        diagnostics = DiagnosticsPatch(override.diagnostics?.verboseLogging ?: base.diagnostics?.verboseLogging).nonEmpty(),
        skills =
            SkillsPatch(
                override.skills?.installed ?: base.skills?.installed,
                override.skills?.disabled ?: base.skills?.disabled,
            ).nonEmpty(),
    )

    private fun validateInclude(path: String) {
        require(path.length in 1..240 && !path.startsWith('/') && '\\' !in path) { "Includes must be relative paths." }
        val segments = path.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." } && segments.all { SEGMENT.matches(it) }) {
            "Include path escapes the selected folder."
        }
    }

    private fun resolvePath(
        parent: String,
        child: String,
    ): String {
        validateInclude(child)
        val prefix = parent.substringBeforeLast('/', "")
        return if (prefix.isEmpty()) child else "$prefix/$child"
    }

    private fun ModelsPatch.nonEmpty() =
        takeIf { text != null || realtime != null || reasoningEffort != null || voiceReasoningEffort != null }

    private fun VoicePatch.nonEmpty() =
        takeIf {
            lookupRetries != null || quietHangUpSeconds != null || endCallAfter != null ||
                provider != null ||
                grokModel != null ||
                grokVoice != null ||
                grokReasoningEffort != null
        }

    private fun AppearancePatch.nonEmpty() = takeIf { dynamicColor != null }

    private fun CapabilitiesPatch.nonEmpty() =
        takeIf {
            screenControl != null || deviceTask != null || webResearch != null ||
                stallPeriodSeconds != null || callAgent != null || twilioCalls != null
        }

    private fun CallAgentPatch.nonEmpty() =
        takeIf {
            vadThreshold != null || vadPrefixPaddingMillis != null || vadSilenceMillis != null || listenInByDefault != null ||
                whatsAppEnabled != null || voice != null
        }

    private fun WebResearchPatch.nonEmpty() = takeIf { enabled != null || model != null || effort != null || timeoutSeconds != null }

    private fun MessagingPatch.nonEmpty() = takeIf { enabled != null || replies != null || bridges != null }

    private fun PromptPatch.nonEmpty() = takeIf { source != null || components != null }

    private fun PackagesPatch.nonEmpty() =
        takeIf {
            repository != null || repositories != null || legacyBundledInstances != null || installed != null ||
                waitMillis != null || services != null || serviceBindings != null || appliedDefaults != null ||
                autoEnabled != null || revisions != null
        }

    private fun ServicesPatch.nonEmpty() = takeIf { http != null }

    private fun ExtensionsPatch.nonEmpty() = takeIf { grants != null }

    private fun CredentialsPatch.nonEmpty() = takeIf { required != null }

    private fun RememberedPatch.nonEmpty() = takeIf { chosenNumbers != null }

    private fun DevicePatch.nonEmpty() = takeIf { authorizations != null }

    private fun SkillsPatch.nonEmpty() = takeIf { installed != null || disabled != null }

    private fun DiagnosticsPatch.nonEmpty() = takeIf { verboseLogging != null }

    private fun String.modelName() = require(length in 1..100 && none(Char::isWhitespace)) { "Invalid model name." }

    private fun String.uuid(label: String) = require(UUID.fromString(this).toString() == this) { "Invalid $label instance." }

    private fun String.https(label: String) {
        val uri = URI(this)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null) { "$label must be HTTPS." }
    }

    private fun String.httpsOrigin() {
        val uri = URI(this)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.path in listOf("", "/")) {
            "Service endpoint must be an HTTPS origin."
        }
        require(uri.query == null && uri.fragment == null)
    }

    private fun String.websocketEndpoint() {
        val uri = URI(this)
        val secure = uri.scheme == "wss"
        require(
            (secure || (uri.scheme == "ws" && uri.host in setOf("localhost", "127.0.0.1"))) &&
                uri.host != null && uri.port in 1024..65535 && uri.userInfo == null && uri.path == "/device",
        ) {
            "Broker endpoint must use secure WebSocket, except for localhost forwarding."
        }
        require(uri.query == null && uri.fragment == null)
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    fun fingerprint(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).hex()

    private val SEGMENT = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val PACKAGE_SECRET = Regex("package/[0-9a-f-]{36}/basic")
    private val SERVICE_SECRET = Regex("service/[a-z][a-z0-9-]{0,63}/(basic|bearer)")
    private val MESSAGING_SECRET = Regex("messaging/[a-z][a-z0-9-]{0,63}/bearer")
    private val SERVICE_NAME = Regex("[a-z][a-z0-9-]{0,63}")
    private const val MAX_MESSAGING_BRIDGES = 16
    private const val MAX_TOOL_ENTRIES = 256
    private val TOOL_PARAMETER = Regex("[A-Za-z][A-Za-z0-9_]{0,63}")

    /** Service names the shared messaging tools already give a meaning. */
    val RESERVED_MESSAGING_SERVICES = setOf("sms", "notifications")
    private val MESSAGING_IDENTITY =
        Regex("[0-9]+:[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+:[0-9]+:[0-9a-f]{64}(?:,[0-9a-f]{64})*")
    private val PROVIDER_SECRETS =
        mapOf(
            "provider/openai-api" to "openai-api-key",
            "provider/xai-api" to "xai-api-key",
            "provider/gemini-api" to "gemini-api-key",
            "provider/anthropic-api" to "anthropic-api-key",
            "provider/chatgpt" to "chatgpt-account",
            "provider/broker" to "broker-link",
            "provider/spotify-account" to "spotify-account",
            TWILIO_CALLS_SECRET to "twilio-api-key",
        )
    private const val BROKER_SECRET = "provider/broker"
    val DEVICE_AUTHORIZATIONS =
        setOf(
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_CONTACTS",
            "android.permission.READ_SMS",
            "android.permission.SEND_SMS",
            "android.permission.CALL_PHONE",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.POST_NOTIFICATIONS",
            "android.role.ASSISTANT",
            "android.notification-listener",
            "shizuku",
            com.colonelpanic.eva.adapters.android.ContentProviderAccess.MOVA_READ_TODOS,
        )

    /** The API key that mints the Twilio call route's access tokens; never portable. */
    const val TWILIO_CALLS_SECRET = "provider/twilio-calls"

    fun packageSecretId(instance: String) = "package/$instance/basic"

    fun serviceSecretId(
        name: String,
        scheme: String = "basic",
    ) = "service/$name/$scheme"

    fun messagingSecretId(name: String) = "messaging/$name/bearer"

    const val CALL_SECRET_PREFIX = "call/"
    const val CALL_CREDENTIAL_KIND = "call-keypad"
    private val CALL_REFERENCE = Regex("[a-z0-9]+(?:[._/-][a-z0-9]+)*")

    /** The reference the call agent names, such as `bank/pin`; its secret ID is [callSecretId]. */
    fun isCallCredentialReference(reference: String) = reference.length <= 64 && CALL_REFERENCE.matches(reference)

    fun isCallCredentialLabel(label: String) = label.isNotBlank() && label.length <= 100 && label.none(Char::isISOControl)

    fun callSecretId(reference: String) = CALL_SECRET_PREFIX + reference

    const val EXTENSION_SECRET_PREFIX = "extension/"

    /** A credential an installed extension's descriptor declares, provisioned on each device. */
    const val EXTENSION_CREDENTIAL_KIND = "extension-credential"
    private val EXTENSION_SECRET =
        Regex("extension/[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+/[a-z][a-z0-9_]{0,31}")

    fun extensionSecretId(
        packageName: String,
        name: String,
    ) = "$EXTENSION_SECRET_PREFIX$packageName/$name"

    fun isExtensionSecretId(id: String) = id.length <= 300 && EXTENSION_SECRET.matches(id)

    fun isMessagingBridgeName(name: String) = SERVICE_NAME.matches(name) && name !in RESERVED_MESSAGING_SERVICES

    private fun com.colonelpanic.eva.adapters.declarative.PackageDefinition.httpOrigins(): Set<String> =
        httpBindings().map { it.origin }.toSet()
}

/**
 * The owner's Twilio account as the Twilio call route uses it. None of it is secret: the API key
 * that signs access tokens is a device-local credential.
 */
@Serializable
data class TwilioCallsConfiguration(
    val accountSid: String,
    /** The TwiML application whose voice URL dials the `To` parameter. */
    val twimlAppSid: String,
    /** The Twilio number or verified caller ID the other party sees, in E.164. */
    val callerId: String,
) {
    init {
        require(Regex("AC[0-9a-fA-F]{32}").matches(accountSid)) { "A Twilio account SID is AC followed by 32 hexadecimal characters." }
        require(Regex("AP[0-9a-fA-F]{32}").matches(twimlAppSid)) { "A TwiML app SID is AP followed by 32 hexadecimal characters." }
        require(Regex("\\+[1-9][0-9]{6,14}").matches(callerId)) { "The Twilio caller ID must be an E.164 number such as +15551234567." }
    }
}

@Serializable
data class DeviceTaskConfiguration(
    /** Preference order; a task uses the first that is ready and falls back before its first action. */
    val backends: List<String> = BACKENDS,
    val portalPort: Int = 8080,
    val credential: String = "device/portal",
    val model: String = "gpt-6-sol",
    val reasoningEffort: String = "low",
    /** Skydive plans each input itself, so it has its own scale. Lower is faster. */
    val skydiveEffort: String = "low",
    /** Sends the microphone during a Skydive session so requests can be spoken. */
    val skydiveVoice: Boolean = true,
    /** Read only: obsolete execution caps are discarded when configuration is decoded. */
    @SerialName("maxSteps") val legacyMaxSteps: Int? = null,
    @SerialName("maxMillis") val legacyMaxMillis: Long? = null,
    @SerialName("modelTimeoutMillis") val legacyModelTimeoutMillis: Long? = null,
    val maxScreens: Int = 6,
    val historyLines: Int = 30,
    @SerialName("maxRefusals") val legacyMaxRefusals: Int? = null,
    @SerialName("maxScreenshots") val legacyMaxScreenshots: Int? = null,
    val launchAliases: Map<String, List<String>> = com.colonelpanic.eva.devicecontrol.worker.DEFAULT_LAUNCH_ALIASES,
) {
    init {
        require(backends.isNotEmpty() && backends.distinct() == backends && backends.all { it in BACKENDS }) {
            "Device task backends must be a non-empty list drawn from ${BACKENDS.joinToString()}."
        }
        require(portalPort in 1..65535 && credential == "device/portal")
        require(model.isNotBlank() && model.length <= 100 && reasoningEffort in setOf("low", "medium", "high"))
        require(skydiveEffort in SKYDIVE_EFFORTS) { "Skydive effort must be one of ${SKYDIVE_EFFORTS.joinToString()}." }
        com.colonelpanic.eva.devicecontrol.worker.WorkerSettings(
            maxScreens,
            historyLines,
            launchAliases,
        )
    }

    fun withoutLegacyLimits() =
        copy(
            legacyMaxSteps = null,
            legacyMaxMillis = null,
            legacyModelTimeoutMillis = null,
            legacyMaxRefusals = null,
            legacyMaxScreenshots = null,
        )

    companion object {
        val BACKENDS = listOf("portal", "shizuku")
        val SKYDIVE_EFFORTS = listOf("none", "xlow", "low", "medium", "high")
    }
}
