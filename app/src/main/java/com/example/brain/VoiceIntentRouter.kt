package com.example.brain

import android.content.Context
import android.util.Log
import com.example.ai.GeminiBrain
import com.example.data.JarvisCommandResponse
import com.example.data.MessageEntity
import com.example.engine.AppAutomationEngine
import com.example.engine.AudioPlaybackEngine
import com.example.engine.AutomationEngine
import com.example.engine.DeviceController
import com.example.engine.KaliCommandEngine
import com.example.engine.NetworkController
import com.example.engine.RootCommandEngine
import com.example.engine.TermuxCommandEngine
import com.example.engine.VoicePromptNormalizer
import com.example.engine.WeatherManager
import com.example.executor.IntentExecutionLayer
import com.example.service.AcousticEchoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

class VoiceIntentRouter private constructor(private val context: Context) {

    companion object {
        private const val TAG = "VoiceIntentRouter"

        @Volatile
        private var INSTANCE: VoiceIntentRouter? = null

        fun getInstance(context: Context): VoiceIntentRouter {
            return INSTANCE ?: synchronized(this) {
                val instance = VoiceIntentRouter(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }

    private val geminiBrain = GeminiBrain()
    private val memoryBrain = MemoryBrain.getInstance(context)
    private val taskPlanner = TaskPlanner.getInstance(context)

    /** How sure we are that the current speech was meant for Jarvis (used with the always-open mic). */
    data class AddressingContext(
        val explicitlyAddressed: Boolean = true,      // wake word, typed text, button, voice reply
        val secondsSinceLastReply: Long = 9999L,      // since Jarvis last finished speaking
        val secondsSinceMicArmed: Long = 9999L,       // since the user pressed the mic button
        val lastReplyWasQuestion: Boolean = false
    )

    private fun buildInteractionContext(a: AddressingContext, wakeWordUsed: Boolean): String {
        val last = if (a.secondsSinceLastReply >= 9999L) "never in this session" else "${a.secondsSinceLastReply} seconds ago"
        val armed = if (a.secondsSinceMicArmed >= 9999L) "no" else "yes, ${a.secondsSinceMicArmed} seconds ago"
        return "INTERACTION_CONTEXT:\n" +
            "- wake word or typed text used: ${if (a.explicitlyAddressed || wakeWordUsed) "yes" else "no"}\n" +
            "- Jarvis last spoke: $last\n" +
            "- your last reply was a question: ${if (a.lastReplyWasQuestion) "yes" else "no"}\n" +
            "- user just pressed the mic button: $armed"
    }

    data class RouterResult(
        val spokenResponse: String,
        val moduleUsed: String,
        val details: List<String> = emptyList(),
        val executionSuccess: Boolean = true,
        val isAwaitingConfirmation: Boolean = false,
        /** True when the answer was already spoken sentence by sentence while Gemini was still writing it. */
        val alreadySpoken: Boolean = false
    )

    @Volatile private var lastCommandForLog: com.example.data.JarvisCommandResponse? = null

    private data class MemoryTexts(val at: Long, val brain: String, val permanent: String, val structured: String)
    @Volatile private var memoryContextCache: MemoryTexts? = null
    @Volatile private var pendingSkillSuggestion: String = ""

    /** Background self-training: lets Gemini refresh the description of how the user talks, when enough new sentences came in. */
    suspend fun learnStyleIfDue(apiKey: String, model: String) {
        if (apiKey.isBlank()) return
        com.example.learning.StyleLearner.distill(context) { sys, usr ->
            geminiBrain.generateOnce(apiKey, model, sys, usr, temperature = 0.5)
        }
    }

    /** Keeps the cache of Gemini-written short lines (thinking sounds, acknowledgements, ...) fresh. Background only. */
    fun warmUpBrain(apiKey: String) { geminiBrain.warmUp(apiKey) }

    suspend fun refreshPhrasesIfDue(apiKey: String, model: String) {
        if (apiKey.isBlank() || !com.example.learning.PhraseBank.due(context)) return
        com.example.learning.PhraseBank.refresh(context) { sys, usr ->
            geminiBrain.generateOnce(apiKey, model, sys, usr, json = true, temperature = 0.9)
        }
    }

    /** One short spoken line for a situation, written by Gemini in the user's style. Null when Gemini is unreachable. */
    suspend fun lineFor(apiKey: String, model: String, situation: String): String? {
        if (apiKey.isBlank()) return null
        val style = try { com.example.learning.StyleLearner.promptBlock(context) } catch (_: Exception) { "" }
        val system = "You are Jarvis (जारविस), a voice assistant talking live with your user. Say ONE short spoken line (at most 14 words) for the situation below, " +
            "in the user's own language mix and tone. No quotation marks, no emojis, no explanation.\n$style"
        return geminiBrain.generateOnce(apiKey, model, system, situation, json = false, temperature = 0.8)?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
    }

    // Whole words only: "rain" must not fire on "train" or "brain", and "badal" (cloud) not on "badal do" (change it).
    private val WEATHER_WORDS = Regex(
        "(?<![\\p{L}\\p{M}])(weather|rain|raining|forecast|temperature|barish|dhoop|thandi|garmi|climate|umbrella|mausam)(?![\\p{L}\\p{M}])" +
            "|मौसम|बारिश|तापमान|धूप|ठंड|गर्मी|बादल|छाता"
    )

    private val TOOL_WORDS = Regex(
        "(?<![\\p{L}\\p{M}])(scan|port|ports|wifi|wi-fi|ping|network|nmap|ip|dns|device|devices|connected|kali|termux|root|shell|terminal|command|hotspot|packet|ssh|router|signal|internet|speed|file|files|folder|install|system|reboot|restart|rm|delete)(?![\\p{L}\\p{M}])" +
            "|स्कैन|पोर्ट|वाईफाई|वाई-फाई|वाई फाई|वाईफ़ाई|पिंग|नेटवर्क|आईपी|डिवाइस|जुड़|काली|टर्मक्स|रूट|टर्मिनल|कमांड|हॉटस्पॉट|राउटर|सिग्नल|इंटरनेट|स्पीड|फाइल|फोल्डर|इंस्टॉल|सिस्टम|रिबूट|रीस्टार्ट|डिलीट"
    )

    /** Runs the command, then keeps a record of it so the user can undo / fix / repeat it by voice. */
    suspend fun routeAndExecute(
        userQuery: String,
        apiKey: String,
        selectedModel: String,
        history: List<MessageEntity>,
        onStatusChange: (String) -> Unit,
        onProgress: (String) -> Unit,
        onOutputLine: (String) -> Unit,
        onImmediateSpeak: ((String) -> Unit)? = null,
        addressing: AddressingContext = AddressingContext(),
        onSpeechChunk: ((String) -> Unit)? = null,
        allowMultiStep: Boolean = true
    ): RouterResult {
        val before = try { com.example.engine.ActionLog.snapshot(context) } catch (_: Exception) { "" }
        lastCommandForLog = null
        if (allowMultiStep) com.example.engine.PerfTrace.begin()
        val rawResult = routeAndExecuteInner(
            userQuery, apiKey, selectedModel, history, onStatusChange, onProgress, onOutputLine, onImmediateSpeak, addressing, onSpeechChunk, allowMultiStep
        )
        if (allowMultiStep) com.example.engine.PerfTrace.end(rawResult.moduleUsed)
        // Whatever path produced it, a bare "FACT: ..." is worded by Gemini here (or its plain facts are spoken if Gemini cannot be reached).
        val result = wordFacts(rawResult, userQuery, apiKey, selectedModel)
        try {
            com.example.engine.ActionLog.recordFromResult(
                request = com.example.engine.ScreenUnlock.redactSecrets(userQuery),
                module = result.moduleUsed,
                spoken = result.spokenResponse,
                success = result.executionSuccess,
                awaitingConfirmation = result.isAwaitingConfirmation,
                command = lastCommandForLog,
                stateBefore = before
            )
        } catch (e: Exception) {
            Log.w(TAG, "ActionLog record failed: ${e.message}")
        }
        return result
    }

    private suspend fun wordFacts(r: RouterResult, userQuery: String, apiKey: String, model: String): RouterResult {
        if (!r.spokenResponse.startsWith("FACT:")) return r
        val facts = r.spokenResponse.removePrefix("FACT:").trim()
        val composed = if (apiKey.isBlank()) null else kotlinx.coroutines.withTimeoutOrNull(2500L) {
            geminiBrain.composeReply(apiKey, model, userQuery, facts, r.executionSuccess)
        }
        return r.copy(spokenResponse = GeminiBrain.sanitizeTtsText(composed?.takeIf { it.isNotBlank() } ?: facts))
    }

    private suspend fun routeAndExecuteInner(
        userQuery: String,
        apiKey: String,
        selectedModel: String,
        history: List<MessageEntity>,
        onStatusChange: (String) -> Unit,
        onProgress: (String) -> Unit,
        onOutputLine: (String) -> Unit,
        onImmediateSpeak: ((String) -> Unit)?,
        addressing: AddressingContext,
        onSpeechChunk: ((String) -> Unit)?,
        allowMultiStep: Boolean
    ): RouterResult = withContext(Dispatchers.IO) {
        val cleanQuery = userQuery.trim()

        // 0. A paused agent run (waiting for a yes/no on a risky step, or for an answer to its question) continues first.
        if (com.example.agent.AgentLoop.hasPending(context)) {
            var yes = taskPlanner.isConfirmation(cleanQuery)
            var no = taskPlanner.isCancellation(cleanQuery)
            // Anything the quick check does not recognise (any other word, any other language) is judged by Gemini against the question that was asked.
            if (!yes && !no && apiKey.isNotBlank()) {
                val verdict = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                    geminiBrain.classifyAnswer(apiKey, selectedModel, com.example.agent.AgentLoop.pendingQuestion(), cleanQuery)
                }
                if (verdict == "yes") yes = true else if (verdict == "no") no = true
            }
            if (!com.example.agent.AgentLoop.pendingIsConfirmation() || yes || no) {
                onStatusChange("Executing")
                val env = com.example.agent.AgentLoop.Env(context, geminiBrain, apiKey, selectedModel, onProgress)
                val out = com.example.agent.AgentLoop.resume(env, cleanQuery, approved = yes && !no)
                onStatusChange("Completed")
                return@withContext RouterResult(
                    spokenResponse = GeminiBrain.sanitizeTtsText(out.spoken),
                    moduleUsed = "AGENT",
                    details = listOf("agent resumed"),
                    executionSuccess = out.success,
                    isAwaitingConfirmation = out.awaiting
                )
            } else {
                com.example.agent.AgentLoop.cancelPending()   // the user said something unrelated: the paused run is dropped
            }
        }

        // 1. CHECK FOR PENDING MULTI-STEP TASK PLAN CONFIRMATION
        if (taskPlanner.hasPendingPlan() && !taskPlanner.isCancellation(cleanQuery) && !taskPlanner.isConfirmation(cleanQuery)) {
            // The user said something unrelated: the old question is dropped and this is handled as a new command.
            Log.d(TAG, "Pending plan dropped: '$cleanQuery' is neither a yes nor a no")
            taskPlanner.cancelPendingPlan()
        }
        if (taskPlanner.hasPendingPlan()) {
            Log.d(TAG, "TaskPlanner has active pending plan. Processing confirmation: '$cleanQuery'")
            onStatusChange("Executing")
            val planSpoken = taskPlanner.resolvePendingPlan(cleanQuery) { progressMsg ->
                onProgress(progressMsg)
            }
            return@withContext RouterResult(
                spokenResponse = planSpoken,
                moduleUsed = "TASK_PLAN",
                details = listOf(planSpoken),
                executionSuccess = true,
                isAwaitingConfirmation = false
            )
        }

        // 2. INJECT SYSTEM MEMORY CONTEXT, PERSONALITY & ROUTE THROUGH GEMINI BRAIN
        val contextEngine = ContextEngine.getInstance(context)
        val memoryAiEngine = MemoryAIEngine.getInstance(context)
        // Four database reads, one after the other, on every request. Now in parallel, and the memory texts are reused for 20 seconds
        // (they only change when something is learned, not between two sentences).
        val nowForCache = System.currentTimeMillis()
        val cachedCtx = memoryContextCache
        val memoryTexts = if (cachedCtx != null && nowForCache - cachedCtx.at < 20_000L) cachedCtx else {
            val d1 = async { memoryBrain.buildMemoryContextPrompt() }
            val d2 = async { MemoryManager.getInstance(context).buildPermanentMemoryContext() }
            val d3 = async { memoryAiEngine.buildMemoryContext() }
            MemoryTexts(nowForCache, d1.await(), d2.await(), d3.await()).also { memoryContextCache = it }
        }
        val memoryBrainContext = memoryTexts.brain
        val permMemoryContext = memoryTexts.permanent
        val structuredAiMemory = memoryTexts.structured + MemoryStore.relevantContext(context, cleanQuery)   // memories related to THIS sentence, before answering
        val deviceContextSummary = contextEngine.buildContextSummary()
        com.example.engine.PerfTrace.mark("context")

        // 1. UNIFIED WAKE-WORD DETECTION AND EXTRACTION
        val wakeResult = AcousticEchoManager.detectAndExtractWake(cleanQuery)
        val queryToProcess = if (wakeResult.hasWakeWord && wakeResult.command.isNotBlank()) {
            Log.d("WAKE_GATE", "Unified wake+command stripped in router: '$cleanQuery' -> '${wakeResult.command}'")
            wakeResult.command
        } else {
            cleanQuery
        }
        val queryLower = queryToProcess.lowercase().trim()

        // Is this speech clearly meant for Jarvis? Local keyword shortcuts only run when it is.
        val explicitlyAddressed = addressing.explicitlyAddressed || wakeResult.hasWakeWord
        val recentlyEngaged = addressing.secondsSinceLastReply <= 12L || addressing.secondsSinceMicArmed <= 8L
        val trustLocalFastPaths = explicitlyAddressed || recentlyEngaged

        val isWeatherQuery = WEATHER_WORDS.containsMatchIn(queryLower)

        // The phone's own state, fetched in parallel with the rest of the context so it adds almost no waiting.
        val phoneStateJob = async { try { com.example.engine.PhoneState.snapshot(context) } catch (_: Exception) { "" } }

        val liveWeatherContext = if (isWeatherQuery) {
            onProgress("Checking real-time weather sensors...")
            WeatherManager.buildLiveWeatherContext(context)
        } else ""

        val emotion = PersonalityEngine.detectEmotion(queryToProcess)
        val personalityPrompt = PersonalityEngine.buildPersonalityDirective(emotion, deviceContextSummary)
        val phoneState = phoneStateJob.await()
        val habitHint = try {
            com.example.engine.HabitTracker.hintBlock(context, com.example.engine.Automations.load(context))
        } catch (_: Exception) { "" }
        val baseContext = if (liveWeatherContext.isNotBlank()) {
            "$permMemoryContext\n\n$structuredAiMemory\n\n$liveWeatherContext\n\n$personalityPrompt\n\n$memoryBrainContext"
        } else {
            "$permMemoryContext\n\n$structuredAiMemory\n\n$personalityPrompt\n\n$memoryBrainContext"
        }
        // Jarvis' self-training: how THIS user talks, and the skills Jarvis has learned (both are plain prompt text).
        val styleBlock = try { com.example.learning.StyleLearner.promptBlock(context) } catch (_: Exception) { "" }
        val skillBlock = try { com.example.skills.SkillRegistry.promptBlock(context, queryToProcess) } catch (_: Exception) { "" }
        val suggestion = pendingSkillSuggestion.also { pendingSkillSuggestion = "" }
        val combinedMemoryContext = listOf(baseContext, phoneState, habitHint, styleBlock, skillBlock, suggestion)
            .filter { it.isNotBlank() }.joinToString("\n\n")

        // Offline weather fallback when no API key is available
        if (isWeatherQuery && apiKey.isBlank()) {
            onStatusChange("Completed")
            val liveData = WeatherManager.fetchLiveWeather(context)
            val spokenWeather = if (liveData != null) {
                "अभी तापमान लगभग ${liveData.temperatureC.toInt()} डिग्री सेल्सियस है और आसमान में ${liveData.conditionTextHindi} है।"
            } else {
                "अभी मौसम का डेटा नहीं मिल पा रहा, शायद इंटरनेट या लोकेशन की दिक्कत है। थोड़ी देर बाद फिर पूछिए, मैं झूठा अंदाज़ा नहीं लगाऊँगा।"
            }
            return@withContext RouterResult(
                spokenResponse = spokenWeather,
                moduleUsed = "WEATHER",
                details = listOf("Offline live weather report")
            )
        }

        // A PIN command is handled here, before the sentence reaches Gemini, the logs or the chat history.
        com.example.engine.ScreenUnlock.handlePinCommand(context, queryToProcess)?.let { say ->
            onStatusChange("Completed")
            return@withContext RouterResult(spokenResponse = say, moduleUsed = "SECURITY", details = listOf("PIN command handled on the phone only"), executionSuccess = true)
        }

        // Instant wake-word acknowledgment when called by name alone without any command
        if (wakeResult.hasWakeWord && wakeResult.command.isBlank()) {
            if (apiKey.isBlank()) {
                onStatusChange("Completed")
                val ack = GeminiBrain.offlineWakeLine()
                return@withContext RouterResult(
                    spokenResponse = ack,
                    moduleUsed = "WAKE",
                    details = listOf("Wake word acknowledged")
                )
            }
            // If API key is available, proceed to Gemini Brain below to generate fresh, lively Jarvis-style conversation!
        }

        if (trustLocalFastPaths) {
            handleLocalFastPath(
                cleanQuery = cleanQuery,
                queryToProcess = queryToProcess,
                queryLower = queryLower,
                apiKey = apiKey,
                selectedModel = selectedModel,
                onStatusChange = onStatusChange,
                onProgress = onProgress
            )?.let { return@withContext it }
        }

        onStatusChange("Thinking")
        onProgress("Analyzing intent and routing...")

        // Query Gemini AI Brain with memory context for all queries, chat, commands, and tasks
        // Live feel: for a direct conversation Jarvis starts speaking after the first sentence, while Gemini is still writing.
        // Overheard speech (not explicitly addressed) uses the normal call, because only the JSON can say "not for Jarvis".
        val streamed = if (onSpeechChunk != null && explicitlyAddressed && apiKey.isNotBlank()) {
            geminiBrain.streamVoiceQuery(
                userQuery = queryToProcess,
                apiKey = apiKey,
                modelName = selectedModel,
                history = history,
                memoryContext = combinedMemoryContext,
                interactionContext = "",
                actionContext = com.example.engine.ActionLog.contextBlock(),
                onSentence = onSpeechChunk
            )
        } else null
        val streamedChunks = streamed?.chunksSpoken ?: 0
        val geminiRaw = streamed?.response ?: geminiBrain.processVoiceQueryWithMemory(
            userQuery = queryToProcess,
            apiKey = apiKey,
            modelName = selectedModel,
            history = history,
            memoryContext = combinedMemoryContext,
            interactionContext = if (explicitlyAddressed) "" else buildInteractionContext(addressing, wakeResult.hasWakeWord),
            actionContext = com.example.engine.ActionLog.contextBlock()
        )

        com.example.engine.PerfTrace.mark("gemini")
        val geminiResponse = geminiRaw.copy(parameters = geminiRaw.parameters + mapOf("_raw_query" to queryToProcess))
        lastCommandForLog = geminiResponse
        run {
            val iu = geminiResponse.intent.trim().uppercase()
            if (iu != "CHAT" && iu != "CLARIFY" && geminiResponse.module.trim().uppercase() != "CHAT" && !iu.contains("SKILL") && !iu.contains("STYLE")) {
                val offer = try { com.example.skills.SkillRegistry.noteExecutedRequest(context, queryToProcess) } catch (_: Exception) { "" }
                if (offer.isNotBlank()) pendingSkillSuggestion = offer
            }
        }

        // Always-open mic: speech that was not meant for Jarvis is dropped silently
        if (!explicitlyAddressed && !geminiResponse.addressed_to_jarvis && addressing.secondsSinceMicArmed > 5L) {
            Log.d(TAG, "Ignoring speech not addressed to Jarvis")
            onStatusChange("Completed")
            return@withContext RouterResult(
                spokenResponse = "",
                moduleUsed = "IGNORED",
                details = listOf("Ignored: not addressed to Jarvis"),
                executionSuccess = true
            )
        }

        Log.d(TAG, "Gemini Routed Intent: ${geminiResponse.intent}, Module: ${geminiResponse.module}")
        onProgress("Routing completed: ${geminiResponse.intent.ifBlank { "CHAT" }}")

        // 2.8 LOCKED PHONE: never bypass device authentication. The user must unlock it manually before screen tasks.
        var unlockedByJarvis = false
        run {
            val intUp = geminiResponse.intent.trim().uppercase()
            val chatLike = geminiResponse.module.trim().uppercase() == "CHAT" || intUp == "CHAT" || intUp == "CLARIFY" || intUp.isBlank()
            // Switching an alarm off is done on the clock app's screen, so that one needs an unlocked phone like any screen task.
            val alarmOffOnScreen = intUp.contains("ALARM") && Regex("CANCEL|DISMISS|DELETE|DISABLE|REMOVE|TURN_OFF|CLEAR|UNSET|STOP").containsMatchIn(intUp)
            val noScreenNeeded = !alarmOffOnScreen && Regex("ALARM|TIMER|VOICE|AUTOMATION|PHOTO|PICTURE|SELFIE|CALL|VOLUME|BRIGHTNESS|TORCH|FLASH|TIME|DATE|WEATHER|DISMISS|SET_|MUTE|LIST|MEMORY|NOTIFICATION")
                .containsMatchIn(intUp)
            if (!chatLike && !noScreenNeeded && com.example.engine.ScreenUnlock.isLocked()) {
                onProgress("फ़ोन लॉक है; अनलॉक की स्थिति जाँच रहा हूँ...")
                val u = com.example.engine.ScreenUnlock.ensureUnlocked(context)
                unlockedByJarvis = u.unlockedByJarvis
                if (!u.usable) {
                    onStatusChange("Completed")
                    return@withContext RouterResult(
                        spokenResponse = GeminiBrain.sanitizeTtsText(
                            kotlinx.coroutines.withTimeoutOrNull(3500L) {
                                geminiBrain.composeReply(apiKey, selectedModel, queryToProcess,
                                    "FACT: the phone is locked and Jarvis could not open it (${u.reason}). The task was NOT done. Tell the user what they can do (unlock once, or tell Jarvis the PIN).", false)
                            } ?: "फ़ोन लॉक है और मैं उसे खोल नहीं पाया, इसलिए काम नहीं हुआ।"
                        ),
                        moduleUsed = "SECURITY",
                        details = listOf("Locked: ${u.reason}"),
                        executionSuccess = false
                    )
                }
            }
        }

        // 2.9 NEVER RUN A TOOL FROM A MISHEARD FRAGMENT.
        // Gemini decides the action; this only checks that the user's own words really mention what Gemini
        // is about to run. A lone "prompt" / "message" must never start a scan or send a message.
        run {
            val modUp = geminiResponse.module.trim().uppercase()
            val intUp = geminiResponse.intent.trim().uppercase()
            val cmds = geminiResponse.shell_commands.joinToString(" ").lowercase()
            val isChat = modUp == "CHAT" || intUp == "CHAT" || intUp == "CLARIFY"
            if (!isChat) {
                val isPortScan = Regex("(^|_)PORT(_|$)").containsMatchIn(intUp) || cmds.contains("nmap") ||
                    geminiResponse.parameters["action"].equals("port_scan", ignoreCase = true)
                val isToolAction = modUp in setOf("NETWORK", "KALI", "ROOT", "TERMUX") || intUp.contains("SCAN") ||
                    intUp.contains("NMAP") || isPortScan
                val grounded = TOOL_WORDS.containsMatchIn(queryLower)
                if (isToolAction && !grounded) {
                    Log.w(TAG, "Blocked ungrounded tool action '$intUp/$modUp' for query '$queryLower'")
                    onStatusChange("Completed")
                    return@withContext RouterResult(
                        spokenResponse = GeminiBrain.fallbackLine(),
                        moduleUsed = "CHAT",
                        details = listOf("Blocked: '$queryToProcess' did not clearly ask for $intUp"),
                        executionSuccess = true
                    )
                }
                val hostGiven = !(geminiResponse.parameters["host"] ?: geminiResponse.parameters["target"] ?: geminiResponse.target).isNullOrBlank()
                if (isPortScan && !hostGiven) {
                    onStatusChange("Completed")
                    return@withContext RouterResult(
                        spokenResponse = "FACT: no target was given for the port scan; ask which IP address or host to scan, and say that Jarvis will not pick an address on its own",
                        moduleUsed = "CHAT",
                        details = listOf("Port scan needs an explicit host"),
                        executionSuccess = true,
                        isAwaitingConfirmation = true
                    )
                }
                if (geminiResponse.confidence < 0.6) {
                    onStatusChange("Completed")
                    return@withContext RouterResult(
                        spokenResponse = geminiResponse.spoken_response.ifBlank { GeminiBrain.fallbackLine() },
                        moduleUsed = "CHAT",
                        details = listOf("Low confidence (${geminiResponse.confidence}): asked instead of acting"),
                        executionSuccess = true
                    )
                }
            }
        }

        // Raw Gemini root commands must be a single, non-mutating diagnostic command.
        // Typed device/file/app tools handle supported changes; chained or destructive shell is refused.
        val rootModuleRequested = geminiResponse.module.equals("ROOT", ignoreCase = true)
        val rawRootCommands = geminiResponse.shell_commands.ifEmpty {
            geminiResponse.parameters["command"]?.takeIf { it.isNotBlank() }?.let(::listOf) ?: emptyList()
        }
        if (rootModuleRequested && rawRootCommands.isEmpty()) {
            onStatusChange("Completed")
            return@withContext RouterResult(
                spokenResponse = "FACT: कोई स्पष्ट root command नहीं मिली, इसलिए मैंने natural-language request को shell में नहीं चलाया।",
                moduleUsed = "SECURITY",
                details = listOf("Root route refused: no explicit command"),
                executionSuccess = false
            )
        }
        if (rawRootCommands.isNotEmpty()) {
            val rawCommand = rawRootCommands.joinToString("\n")
            val shellVerdict = com.example.agent.Guardrail.shellVerdict(rawCommand) {
                com.example.engine.RootCommandEngine.isBlockedCommand(it)
            }
            if (shellVerdict.level == com.example.agent.Guardrail.Level.DENY) {
                onStatusChange("Completed")
                return@withContext RouterResult(
                    spokenResponse = "FACT: यह raw root command सुरक्षा नीति के कारण नहीं चलाई गई। इसके लिए उपलब्ध सुरक्षित device या file tool इस्तेमाल करना होगा।",
                    moduleUsed = "SECURITY",
                    details = listOf("Raw root command refused: ${shellVerdict.reason}"),
                    executionSuccess = false
                )
            }
        }

        // Screen tasks use ScreenAgent, so their consent callback must resume that exact engine (not the generic intent executor).
        val intentForConsent = geminiResponse.intent.trim().uppercase()
        if (intentForConsent.contains("SCREEN_TASK") || intentForConsent.contains("SCREEN_AGENT") ||
            geminiResponse.capability.equals("screen.do", ignoreCase = true) || geminiResponse.module.equals("SCREEN_AGENT", ignoreCase = true)) {
            val goal = geminiResponse.parameters["goal"].orEmpty().ifBlank { geminiResponse.goal.ifBlank { queryToProcess } }
            val plan = TaskPlanner.PendingPlan(
                planId = "SCREEN_TASK_${System.currentTimeMillis()}",
                promptForUser = "क्या मैं स्क्रीन पर यह काम करूँ: ${goal.take(360)}?",
                sensitivityReason = "Screen automation can interact with third-party apps",
                options = listOf("हाँ, करो", "रद्द करो"),
                actionCallback = { _, progress ->
                    val result = com.example.engine.ScreenAgent.run(context, geminiBrain, apiKey, selectedModel, goal, progress, allowDelete = false)
                    result.spoken
                }
            )
            taskPlanner.registerPendingPlan(plan)
            return@withContext RouterResult(plan.promptForUser, "TASK_PLAN", listOf("Screen task awaits explicit consent"), true, isAwaitingConfirmation = true)
        }

        // These actions already have guarded agent tools. Route them through that tool loop instead of
        // the legacy executor, so install/uninstall and single-message deletion use the same policy.
        val requestedAppName = geminiResponse.parameters["name"].orEmpty()
            .ifBlank { geminiResponse.parameters["package"].orEmpty() }
            .ifBlank { geminiResponse.target_app.ifBlank { geminiResponse.target } }
        val requestedContact = geminiResponse.parameters["contact"].orEmpty().ifBlank { geminiResponse.target }
        val requestedMessage = geminiResponse.parameters["which"].orEmpty()
            .ifBlank { geminiResponse.parameters["message"].orEmpty() }
            .ifBlank { "the message the user identified" }
        val appOrMessageAction = when {
            intentForConsent.contains("UNINSTALL") || intentForConsent.contains("REMOVE_APP") || intentForConsent.contains("APP_REMOVE") || intentForConsent.contains("APP_DELETE") -> {
                "Uninstall the app $requestedAppName. Find the exact installed package first."
            }
            intentForConsent.contains("INSTALL") -> {
                "Install the app $requestedAppName from Google Play and verify that it is installed."
            }
            intentForConsent.contains("MESSAGE_DELETE") || intentForConsent.contains("DELETE_MESSAGE") || intentForConsent.contains("REMOVE_MESSAGE") ||
                (intentForConsent.contains("DELETE") && intentForConsent.contains("MESSAGE")) -> {
                "Delete exactly one message in ${geminiResponse.parameters["app"].orEmpty().ifBlank { geminiResponse.target_app.ifBlank { "WhatsApp" } }} chat with $requestedContact: $requestedMessage. Never delete the whole chat."
            }
            else -> null
        }
        if (appOrMessageAction != null) {
            val env = com.example.agent.AgentLoop.Env(context, geminiBrain, apiKey, selectedModel, onProgress)
            val out = com.example.agent.AgentLoop.run(env, appOrMessageAction)
            onStatusChange(if (out.awaiting) "Awaiting Confirmation" else "Completed")
            return@withContext RouterResult(
                spokenResponse = GeminiBrain.sanitizeTtsText(out.spoken),
                moduleUsed = "AGENT_GUARDED_ACTION",
                details = listOf("Action routed through guarded agent"),
                executionSuccess = out.success,
                isAwaitingConfirmation = out.awaiting
            )
        }

        // 3. CHECK IF SENSITIVE ACTION REQUIRING USER CONFIRMATION
        val pendingPlanFromRules = taskPlanner.checkAndCreatePlan(
            intent = geminiResponse.intent,
            target = geminiResponse.target_app.ifBlank { geminiResponse.target },
            parameters = geminiResponse.parameters,
            shellCommands = geminiResponse.shell_commands,
            response = geminiResponse
        )

        // Gemini marks risky work itself (requires_confirmation / HIGH risk). Honour that for anything the
        // fixed rules above do not already cover, for example deleting files.
        val geminiIntent = geminiResponse.intent.trim().uppercase()
        val geminiSaysRisky = (geminiResponse.requires_confirmation || geminiResponse.risk_level.equals("HIGH", ignoreCase = true)) &&
            geminiResponse.module.trim().uppercase() != "CHAT" && geminiIntent != "CHAT" && geminiIntent != "CLARIFY"
        // v24 fix (H-1): model-written root commands never run directly. Each line passes Guardrail.shellVerdict (policy)
        // and then needs the user's explicit yes naming the exact command, exactly like the agent's shell.run.
        val rootRouteCmds: List<String> =
            if (pendingPlanFromRules == null && (geminiResponse.module.trim().uppercase() == "ROOT" || geminiResponse.shell_commands.isNotEmpty()))
                geminiResponse.shell_commands.ifEmpty { listOf(geminiResponse.parameters["command"] ?: cleanQuery) }
            else emptyList()
        if (rootRouteCmds.isNotEmpty()) {
            val denied = rootRouteCmds.map { com.example.agent.Guardrail.shellVerdict(it) { c -> RootCommandEngine.isBlockedCommand(c) } }
                .firstOrNull { it.level == com.example.agent.Guardrail.Level.DENY }
            if (denied != null) {
                return@withContext RouterResult(
                    spokenResponse = "यह root कमांड सुरक्षा नीति के कारण नहीं चलाई गई: ${denied.reason}",
                    moduleUsed = "ROOT_BLOCKED",
                    details = listOf("refused: ${denied.reason}"),
                    executionSuccess = false,
                    isAwaitingConfirmation = false
                )
            }
        }
        val rootPlan: TaskPlanner.PendingPlan? = if (rootRouteCmds.isNotEmpty()) TaskPlanner.PendingPlan(
            planId = "ROOT_SHELL_CONFIRM",
            promptForUser = "क्या मैं यह root command चलाऊँ: ${rootRouteCmds.joinToString(" ; ").take(360)}?",
            sensitivityReason = "raw root shell access always requires explicit confirmation",
            options = listOf("हाँ, करो", "रद्द करो"),
            actionCallback = { _, progress ->
                val res = RootCommandEngine.executeBatch(rootRouteCmds, onProgress = { d, t, cmd -> progress("Executing root command $d of $t: $cmd") })
                for (cmd in rootRouteCmds) memoryBrain.recordCommandUsage(cmd, "ROOT", res.exitCode)
                if (res.success) "कमांड चली और exit code 0 मिला।" else "कमांड चली, पर त्रुटि आई (exit ${res.exitCode})।"
            }
        ) else null

        val pendingPlan = pendingPlanFromRules ?: rootPlan ?: if (geminiSaysRisky) {
            TaskPlanner.PendingPlan(
                planId = "GEMINI_RISK_$geminiIntent",
                promptForUser = "यह जोखिम वाला काम है: ${geminiResponse.goal.ifBlank { geminiResponse.intent }}। क्या मैं इसे करूँ?",
                sensitivityReason = "Gemini marked this action as risky",
                options = listOf("हाँ, करो", "रद्द करो"),
                actionCallback = { _, _ ->
                    val res = com.example.executor.IntentExecutionLayer.execute(context, geminiResponse, confirmed = true)
                    res.spokenOverride ?: res.message
                }
            )
        } else null

        if (pendingPlan != null) {
            Log.d(TAG, "Plan requires user confirmation: ${pendingPlan.promptForUser}")
            taskPlanner.registerPendingPlan(pendingPlan)
            return@withContext RouterResult(
                spokenResponse = pendingPlan.promptForUser,
                moduleUsed = "TASK_PLAN",
                details = listOf("Awaiting confirmation: ${pendingPlan.promptForUser}"),
                executionSuccess = true,
                isAwaitingConfirmation = true
            )
        }

        // 4. DISPATCH TO SPECIFIC ENGINE MODULE
        val targetModule = geminiResponse.module.trim().uppercase()
        val intentUpper = geminiResponse.intent.trim().uppercase()
        val dispatchOutcome = dispatchModule(
            targetModule = targetModule,
            intentUpper = intentUpper,
            geminiResponse = geminiResponse,
            cleanQuery = cleanQuery,
            queryToProcess = queryToProcess,
            queryLower = queryLower,
            apiKey = apiKey,
            selectedModel = selectedModel,
            allowMultiStep = allowMultiStep,
            onStatusChange = onStatusChange,
            onProgress = onProgress,
            onOutputLine = onOutputLine
        )
        val logs = dispatchOutcome.logs
        var finalSpokenText = dispatchOutcome.spokenText
        val execSuccess = dispatchOutcome.execSuccess
        val agentAwaiting = dispatchOutcome.agentAwaiting
        val skipCompose = dispatchOutcome.skipCompose

        // Every reply is written by Gemini. Where the app produced the sentence (the outcome of a task), that sentence is only the FACT
        // handed to Gemini, who words it for the user; if Gemini is slow or unavailable the plain factual sentence is spoken as it is.
        com.example.engine.PerfTrace.mark("task")
        val appWroteIt = finalSpokenText.isNotBlank() && finalSpokenText.trim() != geminiResponse.spoken_response.trim()
        val isTask = !(targetModule == "CHAT" || intentUpper == "CHAT" || intentUpper == "CLARIFY" || intentUpper == "EXCEPTION" ||
            intentUpper == "ERROR" || intentUpper == "RATELIMIT" || geminiResponse.capability.trim().lowercase() == "chat.general")
        // Steps of a multi-step request only hand back facts; the single final reply is worded once at the end.
        if (appWroteIt && isTask && !skipCompose && allowMultiStep && apiKey.isNotBlank() && streamedChunks == 0) {
            val composed = kotlinx.coroutines.withTimeoutOrNull(2200L) {
                geminiBrain.composeReply(apiKey, selectedModel, queryToProcess, finalSpokenText, execSuccess)
            }
            if (!composed.isNullOrBlank()) finalSpokenText = composed
        }
        com.example.engine.PerfTrace.mark("reply")
        // A bare "FACT: ..." line must never be spoken as it is (Gemini was unreachable).
        if (finalSpokenText.startsWith("FACT:")) {
            finalSpokenText = if (finalSpokenText.contains("did not say which camera")) "सेल्फी लूँ या पीछे वाले कैमरे से?" else
                finalSpokenText.removePrefix("FACT:").trim()
        }

        if (finalSpokenText.isBlank()) {
            finalSpokenText = GeminiBrain.fallbackLine()
        }

        onStatusChange("Completed")
        if (unlockedByJarvis) com.example.engine.ScreenUnlock.lockLater()
        if (execSuccess && isTask) {
            try {
                com.example.engine.HabitTracker.record(context, intentUpper + "|" + (geminiResponse.target_app.ifBlank { geminiResponse.target }.lowercase().take(30)))
            } catch (_: Exception) {}
        }

        RouterResult(
            spokenResponse = GeminiBrain.sanitizeTtsText(finalSpokenText),
            moduleUsed = targetModule.ifBlank { "CORE" },
            details = logs,
            executionSuccess = execSuccess,
            isAwaitingConfirmation = agentAwaiting,
            alreadySpoken = streamedChunks > 0 && geminiResponse.module.trim().uppercase() == "CHAT"
        )
    }

    private data class DispatchOutcome(
        val spokenText: String,
        val execSuccess: Boolean,
        val agentAwaiting: Boolean,
        val skipCompose: Boolean,
        val logs: List<String>
    )

    private suspend fun handleLocalFastPath(
        cleanQuery: String,
        queryToProcess: String,
        queryLower: String,
        apiKey: String,
        selectedModel: String,
        onStatusChange: (String) -> Unit,
        onProgress: (String) -> Unit
    ): RouterResult? {
        // Direct Routine Mode Fast-Paths ONLY when explicitly requested as a mode or routine
        when {
            (queryLower.contains("good morning") || queryLower.contains("subah ho gayi")) && (queryLower.contains("routine") || queryLower.contains("mode") || queryLower.contains("activate") || queryLower.contains("चालू करो")) -> {
                onStatusChange("Executing")
                val routineRes = AutomationEngine.executeRoutine(context, ContextEngine.OperatingMode.GOOD_MORNING) { onProgress(it) }
                return RouterResult(routineRes.spokenResponse, "AUTOMATION", routineRes.actionsExecuted)
            }
            (queryLower.contains("night mode") || queryLower.contains("so jao") || queryLower.contains("good night")) && (queryLower.contains("routine") || queryLower.contains("mode") || queryLower.contains("activate") || queryLower.contains("चालू करो")) -> {
                onStatusChange("Executing")
                val routineRes = AutomationEngine.executeRoutine(context, ContextEngine.OperatingMode.NIGHT) { onProgress(it) }
                return RouterResult(routineRes.spokenResponse, "AUTOMATION", routineRes.actionsExecuted)
            }
            queryLower.contains("gaming mode") || queryLower.contains("game mode") -> {
                onStatusChange("Executing")
                val routineRes = AutomationEngine.executeRoutine(context, ContextEngine.OperatingMode.GAMING) { onProgress(it) }
                return RouterResult(routineRes.spokenResponse, "AUTOMATION", routineRes.actionsExecuted)
            }
            queryLower.contains("work mode") || queryLower.contains("office mode") -> {
                onStatusChange("Executing")
                val routineRes = AutomationEngine.executeRoutine(context, ContextEngine.OperatingMode.WORK) { onProgress(it) }
                return RouterResult(routineRes.spokenResponse, "AUTOMATION", routineRes.actionsExecuted)
            }
            queryLower.contains("driving mode") || queryLower.contains("drive mode") -> {
                onStatusChange("Executing")
                val routineRes = AutomationEngine.executeRoutine(context, ContextEngine.OperatingMode.DRIVING) { onProgress(it) }
                return RouterResult(routineRes.spokenResponse, "AUTOMATION", routineRes.actionsExecuted)
            }
            queryLower.contains("read notification") || queryLower.contains("what are my notification") || queryLower.contains("notification summary") || queryLower.contains("नोटिफिकेशन पढ़ो") -> {
                onStatusChange("Checking Notifications")
                val summary = NotificationBrain.getInstance(context).summarizeAllNotifications()
                return RouterResult(summary, "NOTIFICATION", listOf("Read recent notifications"))
            }
        }

        // 2. LONG / COMPOUND VOICE PROMPT NORMALIZATION & PRE-PARSING
        val parsedPrompt = VoicePromptNormalizer.parse(queryToProcess)
        val localMessagingOk = parsedPrompt.actionType != VoicePromptNormalizer.ActionType.SEND_MESSAGE ||
            (com.example.engine.SmartEntityExtractor.isValidContact(parsedPrompt.targetEntity) &&
                !com.example.engine.SmartEntityExtractor.looksLikeCommandNoise(parsedPrompt.messageContent))
        val localMediaOk = parsedPrompt.actionType != VoicePromptNormalizer.ActionType.PLAY_MUSIC
        if (parsedPrompt.hasExplicitAction && localMessagingOk && localMediaOk) {
            when (parsedPrompt.actionType) {
                VoicePromptNormalizer.ActionType.SEND_MESSAGE -> {
                    onStatusChange("Executing")
                    val goal = "Send this exact message using ${parsedPrompt.targetApp} to contact ${parsedPrompt.targetEntity}: ${parsedPrompt.messageContent}. Do not rewrite or add to the message."
                    val env = com.example.agent.AgentLoop.Env(context, geminiBrain, apiKey, selectedModel, onProgress)
                    val out = com.example.agent.AgentLoop.run(env, goal)
                    onStatusChange(if (out.awaiting) "Awaiting Confirmation" else "Completed")
                    return RouterResult(
                        spokenResponse = GeminiBrain.sanitizeTtsText(out.spoken),
                        moduleUsed = "AGENT_MESSAGE",
                        details = listOf("Message task routed through guarded agent"),
                        executionSuccess = out.success,
                        isAwaitingConfirmation = out.awaiting
                    )
                }

                VoicePromptNormalizer.ActionType.PLAY_MUSIC -> {
                    onStatusChange("Playing Music")
                    onProgress("Playing ${parsedPrompt.targetEntity} on ${parsedPrompt.targetApp}...")
                    val playResult = AudioPlaybackEngine.playTrack(context, parsedPrompt.targetEntity, parsedPrompt.targetApp)
                    onStatusChange("Completed")
                    val isYt = parsedPrompt.targetApp.equals("youtube", ignoreCase = true)
                    val spokenPlay = when {
                        isYt -> playResult.message
                        playResult.success -> "${parsedPrompt.targetEntity} स्पॉटिफाई पर चला दिया है।"
                        else -> "गाना नहीं चल पाया।"
                    }
                    return RouterResult(
                        spokenResponse = GeminiBrain.sanitizeTtsText(spokenPlay),
                        moduleUsed = if (isYt) "YOUTUBE" else "SPOTIFY",
                        details = listOf(playResult.message),
                        executionSuccess = playResult.success
                    )
                }

                VoicePromptNormalizer.ActionType.OPEN_APP -> {
                    onStatusChange("Launching App")
                    onProgress("Opening ${parsedPrompt.targetApp}...")
                    val launchResult = DeviceController.openApp(context, parsedPrompt.targetApp)
                    onStatusChange("Completed")
                    val responseMsg = if (launchResult.success) "हाँ, ${parsedPrompt.targetApp} खोल दिया है।" else launchResult.message
                    return RouterResult(
                        spokenResponse = GeminiBrain.sanitizeTtsText(responseMsg),
                        moduleUsed = "DEVICE",
                        details = listOf(launchResult.message),
                        executionSuccess = launchResult.success
                    )
                }

                VoicePromptNormalizer.ActionType.DEVICE_CONTROL -> {
                    onStatusChange("Executing")
                    onProgress("Executing device control ${parsedPrompt.targetApp} (${parsedPrompt.targetEntity})...")
                    val spokenMsg: String
                    val logDetails = mutableListOf<String>()

                    when (parsedPrompt.targetApp) {
                        "torch" -> {
                            val enable = when (parsedPrompt.targetEntity) {
                                "on" -> true
                                "off" -> false
                                else -> null
                            }
                            val res = DeviceController.toggleFlashlight(context, enable)
                            logDetails.add(res.message)
                            spokenMsg = if (res.success) {
                                if (parsedPrompt.targetEntity == "off") "टॉर्च बंद कर दी है।" else "हाँ, टॉर्च चालू कर दी है।"
                            } else res.message
                        }
                        "bluetooth" -> {
                            val enable = parsedPrompt.targetEntity == "on"
                            val res = DeviceController.toggleBluetooth(enable)
                            logDetails.add(res.message)
                            spokenMsg = if (res.success) {
                                if (enable) "हाँ, ब्लूटूथ चालू कर दिया है।" else "ब्लूटूथ बंद कर दिया है।"
                            } else res.message
                        }
                        "wifi" -> {
                            val enable = parsedPrompt.targetEntity == "on"
                            val res = DeviceController.toggleWiFi(enable)
                            logDetails.add(res.message)
                            spokenMsg = if (res.success) {
                                if (enable) "हाँ, वाई-फाई चालू कर दिया है।" else "वाई-फाई बंद कर दिया है।"
                            } else res.message
                        }
                        "volume" -> {
                            val action = parsedPrompt.targetEntity
                            val res = DeviceController.setVolume(context, action)
                            logDetails.add(res.message)
                            spokenMsg = when (action) {
                                "mute" -> "आवाज़ म्यूट कर दी गई है।"
                                "max" -> "आवाज़ पूरी बढ़ा दी गई है।"
                                "down" -> "आवाज़ कम कर दी गई है।"
                                else -> "आवाज़ बढ़ा दी गई है।"
                            }
                        }
                        "brightness" -> {
                            val pct = parsedPrompt.targetEntity.toIntOrNull() ?: 70
                            val res = DeviceController.setBrightness(pct)
                            logDetails.add(res.message)
                            spokenMsg = "स्क्रीन ब्राइटनेस सेट कर दी गई है।"
                        }
                        "screenshot" -> {
                            val res = DeviceController.takeScreenshot()
                            logDetails.add(res.message)
                            spokenMsg = if (res.success) "स्क्रीनशॉट ले लिया गया है।" else res.message
                        }
                        "battery" -> {
                            val metrics = DeviceController.getSystemMetrics(context)
                            logDetails.add("Battery: ${metrics.batteryPct}%, Temp: ${metrics.thermalTempCelsius}°C")
                            spokenMsg = metrics.summaryHindi
                        }
                        else -> {
                            spokenMsg = "डिवाइस कमांड निष्पादित कर दिया गया है।"
                        }
                    }

                    onStatusChange("Completed")
                    return RouterResult(
                        spokenResponse = GeminiBrain.sanitizeTtsText(spokenMsg),
                        moduleUsed = "DEVICE",
                        details = logDetails,
                        executionSuccess = true
                    )
                }

                VoicePromptNormalizer.ActionType.TIME_QUERY -> {
                    onStatusChange("Checking Time")
                    val isDate = parsedPrompt.targetApp == "date"
                    val spokenMsg = com.example.engine.CoreActions.clockAnswer(isDate)
                    onStatusChange("Completed")
                    return RouterResult(
                        spokenResponse = GeminiBrain.sanitizeTtsText(spokenMsg),
                        moduleUsed = "SYSTEM",
                        details = listOf(spokenMsg),
                        executionSuccess = true
                    )
                }

                VoicePromptNormalizer.ActionType.DIRECT_CHAT -> {
                    if (apiKey.isBlank()) {
                        onStatusChange("Completed")
                        val responseMsg = parsedPrompt.messageContent.ifBlank { GeminiBrain.offlineWakeLine() }
                        return RouterResult(
                            spokenResponse = GeminiBrain.sanitizeTtsText(responseMsg),
                            moduleUsed = "CHAT",
                            details = listOf("Offline direct conversational response"),
                            executionSuccess = true
                        )
                    }
                }

                else -> { /* Proceed to Gemini AI */ }
            }
        }
        return null
    }

    private suspend fun dispatchModule(
        targetModule: String,
        intentUpper: String,
        geminiResponse: JarvisCommandResponse,
        cleanQuery: String,
        queryToProcess: String,
        queryLower: String,
        apiKey: String,
        selectedModel: String,
        allowMultiStep: Boolean,
        onStatusChange: (String) -> Unit,
        onProgress: (String) -> Unit,
        onOutputLine: (String) -> Unit
    ): DispatchOutcome {
        val logs = mutableListOf<String>()
        var finalSpokenText = geminiResponse.spoken_response
        var execSuccess = true
        var agentAwaiting = false
        var skipCompose = false

        when {
            targetModule == "AGENT" || intentUpper.contains("AGENT") -> {
                onStatusChange("Executing")
                val goal = (geminiResponse.parameters["goal"] ?: geminiResponse.goal).ifBlank { queryToProcess }
                val env = com.example.agent.AgentLoop.Env(context, geminiBrain, apiKey, selectedModel, onProgress)
                val out = com.example.agent.AgentLoop.run(env, goal)
                execSuccess = out.success
                agentAwaiting = out.awaiting
                skipCompose = true
                finalSpokenText = out.spoken
            }

            intentUpper.contains("SKILL") -> {
                onStatusChange("Executing")
                val p = geminiResponse.parameters
                when {
                    Regex("REMOVE|DELETE|FORGET|DISABLE").containsMatchIn(intentUpper) -> {
                        val nm = p["name"].orEmpty().ifBlank { p["skill"].orEmpty() }
                        val ok = com.example.skills.SkillRegistry.remove(context, nm)
                        execSuccess = ok
                        finalSpokenText = if (ok) "FACT: the skill \"$nm\" was removed." else "FACT: no skill named \"$nm\" was found, so nothing was removed."
                    }
                    Regex("LIST|SHOW|WHAT|HAVE").containsMatchIn(intentUpper) -> {
                        finalSpokenText = com.example.skills.SkillRegistry.spokenList(context)
                    }
                    else -> {
                        val trig = (p["triggers"] ?: p["trigger"] ?: "").split("|", ",", ";").map { it.trim() }.filter { it.isNotBlank() }
                        val sk = com.example.skills.SkillRegistry.add(
                            context,
                            p["name"].orEmpty().ifBlank { geminiResponse.goal },
                            p["description"].orEmpty(),
                            trig,
                            p["instructions"].orEmpty().ifBlank { p["procedure"].orEmpty() }
                        )
                        execSuccess = sk != null
                        finalSpokenText = if (sk != null) "FACT: new skill learned and saved: \"${sk.name}\"." else
                            "FACT: the skill could not be saved because the name or the steps were missing (or it contained a password). Ask the user to say the steps again."
                    }
                }
                logs.add(finalSpokenText)
            }

            intentUpper.contains("LEARN_STYLE") || intentUpper.contains("FORGET_STYLE") || intentUpper.contains("RESET_STYLE") || intentUpper.contains("SET_STYLE") -> {
                onStatusChange("Executing")
                if (intentUpper.contains("FORGET") || intentUpper.contains("RESET")) {
                    com.example.learning.StyleLearner.resetAll(context)
                    finalSpokenText = "FACT: everything learned about the user's way of talking was erased; Jarvis starts fresh."
                } else {
                    val rule = geminiResponse.parameters["rule"].orEmpty().ifBlank { geminiResponse.parameters["style"].orEmpty() }.ifBlank { queryToProcess }
                    val ok = com.example.learning.StyleLearner.addRule(context, rule)
                    execSuccess = ok
                    if (finalSpokenText.isBlank()) finalSpokenText = if (ok) "FACT: noted, Jarvis will talk that way from now on." else "FACT: the style instruction was too short to learn."
                }
                logs.add(finalSpokenText)
            }

            targetModule == "KALI" || intentUpper.contains("KALI") || intentUpper.contains("NETHUNTER") -> {
                onStatusChange("Running Tool")
                val tool = geminiResponse.tool_name.ifBlank {
                    geminiResponse.parameters["tool"] ?: geminiResponse.parameters["command"] ?: "nmap"
                }
                val args = geminiResponse.parameters["args"] ?: geminiResponse.parameters["target"] ?: ""
                onProgress("Executing Kali tool $tool...")

                val kaliResult = KaliCommandEngine.execute(
                    tool = tool,
                    arguments = args,
                    onProgress = { onProgress(it) },
                    onOutputLine = { onOutputLine(it) }
                )

                logs.add("Kali Tool [$tool]: Exit ${kaliResult.exitCode}")
                if (kaliResult.output.isNotBlank()) logs.add(kaliResult.output)
                if (kaliResult.error.isNotBlank()) logs.add("ERR: ${kaliResult.error}")

                memoryBrain.recordCommandUsage("kali $tool $args", "KALI", kaliResult.exitCode)

                if (finalSpokenText.isBlank()) {
                    if (kaliResult.success) {
                        val preview = kaliResult.output.lines().take(3).joinToString(". ")
                        finalSpokenText = "FACT: the Kali tool $tool finished. Output: $preview"
                    } else {
                        finalSpokenText = "FACT: the Kali tool $tool failed: ${kaliResult.error.ifBlank { "unknown error" }}"
                        execSuccess = false
                    }
                }
            }

            targetModule == "TERMUX" || intentUpper.contains("TERMUX") -> {
                onStatusChange("Running Tool")
                val cmd = geminiResponse.parameters["command"] ?: geminiResponse.shell_commands.firstOrNull() ?: cleanQuery
                onProgress("Executing in Termux: $cmd...")

                val termuxResult = TermuxCommandEngine.execute(
                    command = cmd,
                    onOutputLine = {
                        onProgress(it)
                        onOutputLine(it)
                    }
                )

                logs.add("Termux Command: exit=${termuxResult.exitCode}")
                if (termuxResult.output.isNotBlank()) logs.add(termuxResult.output)
                if (termuxResult.error.isNotBlank()) logs.add("ERR: ${termuxResult.error}")

                memoryBrain.recordCommandUsage(cmd, "TERMUX", termuxResult.exitCode)

                if (finalSpokenText.isBlank()) {
                    finalSpokenText = if (termuxResult.success) {
                        val preview = termuxResult.output.lines().take(3).joinToString(". ")
                        "टर्मक्स कमांड पूरा हुआ। $preview"
                    } else {
                        val errDesc = termuxResult.error.ifBlank { "Failure" }
                        "टर्मक्स कमांड में समस्या: $errDesc."
                    }
                }
            }

            targetModule == "NETWORK" || intentUpper.contains("NETWORK") || intentUpper.contains("WIFI") ||
                    intentUpper.contains("PING") || intentUpper.contains("DNS") || intentUpper.contains("CONNECTED") ||
                    queryLower.contains("कौन-कौन") || queryLower.contains("जुड़ा") || queryLower.contains("चिपसेट") -> {
                onStatusChange("Running Tool")
                finalSpokenText = dispatchNetworkModule(
                    intentUpper = intentUpper,
                    geminiResponse = geminiResponse,
                    queryLower = queryLower,
                    initialSpokenText = finalSpokenText,
                    logs = logs,
                    onProgress = onProgress
                )
            }

            allowMultiStep && geminiResponse.steps.size >= 2 && Regex("MULTI_STEP|COMPOUND|SEQUENCE|PLAN_TASK|WORKFLOW").containsMatchIn(intentUpper) -> {
                onStatusChange("Executing")
                val out = com.example.engine.MultiStep.run(this@VoiceIntentRouter, geminiBrain, apiKey, selectedModel, geminiResponse.steps, onProgress)
                execSuccess = out.success
                logs.addAll(out.results.map { "${if (it.success) "OK" else "FAILED"}: ${it.command}" })
                finalSpokenText = "FACT: " + out.facts
            }

            intentUpper.contains("PERFORMANCE") || intentUpper.contains("SPEED_REPORT") -> {
                execSuccess = true
                finalSpokenText = "FACT: " + com.example.engine.PerfTrace.summary()
            }

            Regex("(TAKE|CLICK|CAPTURE|SHOOT|SNAP)_?(A_|THE_|MY_)?(PHOTO|PICTURE|SELFIE|IMAGE)|^SELFIE").containsMatchIn(intentUpper) -> {
                onStatusChange("Executing")
                val facing = com.example.engine.CameraCapture.parseFacing(geminiResponse.parameters["facing"] ?: geminiResponse.parameters["camera"])
                    ?: if (intentUpper.contains("SELFIE")) "front" else null
                if (facing == null) {
                    execSuccess = true
                    finalSpokenText = "FACT: the user wants a photo but did not say which camera, front (selfie) or back. Ask which one."
                } else {
                    onProgress(if (facing == "front") "सेल्फी ले रहा हूँ..." else "फ़ोटो ले रहा हूँ...")
                    val count = geminiResponse.parameters["count"]?.toIntOrNull() ?: 1
                    val shot = com.example.engine.CameraCapture.takePhotos(context, facing, count)
                    execSuccess = shot.success
                    logs.add(shot.detail)
                    finalSpokenText = if (shot.success)
                        "FACT: ${shot.files.size} photo(s) taken with the ${if (facing == "front") "front (selfie)" else "back"} camera and saved in the gallery (DCIM/Camera)."
                    else "FACT: the photo could not be taken (${shot.detail})."
                }
            }

            intentUpper.contains("AUTOMATION") || intentUpper.contains("SCHEDULE_TASK") -> {
                onStatusChange("Executing")
                val a = when {
                    Regex("DELETE|REMOVE|CANCEL|STOP|CLEAR").containsMatchIn(intentUpper) -> com.example.engine.Automations.delete(context, geminiResponse.parameters)
                    Regex("LIST|SHOW|READ|WHAT").containsMatchIn(intentUpper) -> com.example.engine.Automations.list(context)
                    else -> com.example.engine.Automations.create(context, geminiResponse.parameters, queryToProcess)
                }
                execSuccess = a.success
                logs.add(a.spoken)
                finalSpokenText = a.spoken
            }

            intentUpper.contains("SET_COUNTRY") || intentUpper.contains("COUNTRY_CODE") -> {
                onStatusChange("Executing")
                val spoken = (geminiResponse.parameters["country"] ?: geminiResponse.parameters["iso"] ?: "").trim()
                val iso = com.example.utils.PhoneNumbers.isoFromSpoken(spoken)
                if (iso != null && com.example.utils.PhoneNumbers.setCountry(context, iso)) {
                    logs.add("Phone country set to $iso")
                    if (finalSpokenText.isBlank()) finalSpokenText = "FACT: the phone country is now set to $iso; numbers without a country code will use its code"
                } else {
                    execSuccess = false
                    finalSpokenText = "FACT: the country '$spoken' was not recognised; ask the user to say the country name in English"
                }
            }

            intentUpper.contains("SET_AUTO_REPLY") || intentUpper.contains("AUTO_REPLY") -> {
                onStatusChange("Executing")
                val raw = (geminiResponse.parameters["enabled"] ?: geminiResponse.parameters["state"] ?: "").trim().lowercase()
                val on = raw in setOf("true", "on", "yes", "1", "enable", "enabled")
                val off = raw in setOf("false", "off", "no", "0", "disable", "disabled")
                if (on || off) {
                    AutoReplyPolicy.setEnabled(context, on)
                    logs.add("Auto-reply ${if (on) "on" else "off"}")
                    finalSpokenText = "FACT: automatic replies to ordinary chat messages are now ${if (on) "ON: if the user gives no answer, Jarvis replies itself to a plain personal message and says what it sent; codes, bank, private, group and money messages are never answered automatically" else "OFF: Jarvis will only reply when the user says so"}"
                } else {
                    finalSpokenText = "FACT: automatic replies are currently ${if (AutoReplyPolicy.isEnabled(context)) "ON" else "OFF"}"
                }
            }

            intentUpper.contains("SET_VOICE") || intentUpper.contains("VOICE_STYLE") || intentUpper.contains("CHANGE_VOICE") -> {
                onStatusChange("Executing")
                val p = com.example.tts.VoiceStyle.apply(context, geminiResponse.parameters)
                logs.add("Voice profile now pitch=${p.pitch} rate=${p.rate} bass=${p.bass}")
                if (finalSpokenText.isBlank()) finalSpokenText = "FACT: the voice style was changed as asked and Jarvis now speaks in it"
            }

            intentUpper.contains("READ_SCREEN") || intentUpper.contains("SCREEN_READ") || intentUpper.contains("DESCRIBE_SCREEN") ||
                intentUpper.contains("SCREEN_TEXT") || intentUpper.contains("SEE_SCREEN") -> {
                onStatusChange("Executing")
                onProgress("स्क्रीन पढ़ रहा हूँ...")
                val ans = com.example.engine.ScreenReader.answer(
                    context, geminiBrain, apiKey, selectedModel, queryToProcess,
                    geminiResponse.parameters["mode"].orEmpty(), geminiResponse.parameters["focus"].orEmpty()
                )
                execSuccess = ans.success
                logs.add(ans.log)
                finalSpokenText = ans.spoken
            }

            intentUpper.contains("SCREEN_TASK") || intentUpper.contains("SCREEN_AGENT") -> {
                onStatusChange("Executing")
                val goal = geminiResponse.parameters["goal"].orEmpty().ifBlank { geminiResponse.goal.ifBlank { queryToProcess } }
                val res = com.example.engine.ScreenAgent.run(context, geminiBrain, apiKey, selectedModel, goal, onProgress)
                execSuccess = res.success
                logs.addAll(res.steps)
                finalSpokenText = res.spoken
            }

            intentUpper.contains("ANSWER_CALL") || intentUpper.contains("PICK_UP") || intentUpper.contains("ACCEPT_CALL") ||
                intentUpper.contains("REJECT_CALL") || intentUpper.contains("DECLINE_CALL") || intentUpper.contains("END_CALL") -> {
                onStatusChange("Executing")
                val res = if (intentUpper.contains("REJECT") || intentUpper.contains("DECLINE") || intentUpper.contains("END"))
                    DeviceController.rejectCall() else DeviceController.answerCall()
                execSuccess = res.success
                logs.add(res.message)
                finalSpokenText = res.message
            }

            targetModule == "DEVICE" || intentUpper.contains("DEVICE") || intentUpper.contains("VOLUME") ||
                    intentUpper.contains("BRIGHTNESS") || intentUpper.contains("TORCH") || intentUpper.contains("FLASHLIGHT") ||
                    intentUpper.contains("SCREENSHOT") || intentUpper.contains("BLUETOOTH") ||
                    intentUpper.contains("OPEN_APP") || intentUpper.contains("CLOSE_APP") || intentUpper.contains("LAUNCH_APP") ||
                    intentUpper.contains("ALARM") || intentUpper.contains("TIMER") -> {
                onStatusChange("Executing")
                val devRes = dispatchDeviceModule(
                    intentUpper = intentUpper,
                    geminiResponse = geminiResponse,
                    queryToProcess = queryToProcess,
                    apiKey = apiKey,
                    selectedModel = selectedModel,
                    initialSpokenText = finalSpokenText,
                    logs = logs,
                    onProgress = onProgress
                )
                finalSpokenText = devRes.first
                execSuccess = devRes.second
            }

            targetModule == "ROOT" || geminiResponse.shell_commands.isNotEmpty() -> {
                onStatusChange("Running Tool")
                onProgress("Executing root commands...")
                logs.add("Root route refused: commands must be confirmed first")
                execSuccess = false
                finalSpokenText = "FACT: root commands need the user's confirmation first; nothing was run"
            }

            targetModule == "CHAT" || intentUpper == "CHAT" || intentUpper == "EXCEPTION" ||
                    intentUpper == "ERROR" || intentUpper == "RATELIMIT" ||
                    intentUpper.contains("GREETING") || intentUpper.contains("QUESTION") ||
                    intentUpper.contains("CONVERSATION") ||
                    geminiResponse.capability.trim().lowercase() == "chat.general" -> {
                Log.d("CHAT_GATE", "VoiceIntentRouter: Pure conversational response (intent='$intentUpper', module='$targetModule'). Bypassing tool execution.")
                logs.add("Chat: Handled conversationally without external execution")
            }

            else -> {
                onStatusChange("Executing")
                val execResult = IntentExecutionLayer.execute(context, geminiResponse)
                logs.addAll(execResult.details)
                execSuccess = execResult.success
                if (!execResult.spokenOverride.isNullOrBlank()) {
                    finalSpokenText = execResult.spokenOverride
                }
            }
        }

        return DispatchOutcome(
            spokenText = finalSpokenText,
            execSuccess = execSuccess,
            agentAwaiting = agentAwaiting,
            skipCompose = skipCompose,
            logs = logs
        )
    }

    private suspend fun dispatchNetworkModule(
        intentUpper: String,
        geminiResponse: JarvisCommandResponse,
        queryLower: String,
        initialSpokenText: String,
        logs: MutableList<String>,
        onProgress: (String) -> Unit
    ): String {
        var finalSpokenText = initialSpokenText
        val action = geminiResponse.parameters["action"]?.uppercase() ?: intentUpper
        when {
            action.contains("CONNECTED") || action.contains("DEVICE") || queryLower.contains("कौन-कौन") ||
                    queryLower.contains("जुड़ा") || queryLower.contains("चिपसेट") || queryLower.contains("connected") -> {
                onProgress("चिपसेट और ड्राइवर चेक हो रहा है...")

                val chipset = NetworkController.detectWifiChipsetAndDrivers { onProgress(it) }
                logs.add("Wi-Fi Chipset: ${chipset.chipsetName}")
                logs.add("Driver: ${chipset.driverName} (Loaded: ${chipset.isDriverLoaded}, Interface: ${chipset.interfaceName})")
                for (d in chipset.details) logs.add(d)

                onProgress("नेटवर्क स्कैन हो रहा है...")
                val connectedDevices = NetworkController.scanNetworkConnectedDevices(context) { onProgress(it) }

                logs.add("Found ${connectedDevices.size} connected devices:")
                for (dev in connectedDevices) {
                    logs.add(" - ${dev.ip} [${dev.mac}] (${dev.vendor}) ${if (dev.isGateway) "[ROUTER]" else ""}")
                }

                val summaryList = connectedDevices.take(3).map { "${it.ip} (${it.vendor})" }
                val summaryText = if (summaryList.isNotEmpty()) summaryList.joinToString(", ") else "कोई अन्य डिवाइस नहीं मिला"

                finalSpokenText = if (finalSpokenText.isBlank()) {
                    "FACT: the scan finished. Wi-Fi chipset ${chipset.chipsetName} is active and ${connectedDevices.size} devices are connected: $summaryText"
                } else {
                    "$finalSpokenText. ${connectedDevices.size} devices are connected to the network: $summaryText"
                }
            }

            action.contains("PING") -> {
                val host = geminiResponse.parameters["host"] ?: "8.8.8.8"
                onProgress("Pinging $host...")
                val (pingOk, pingOut) = NetworkController.pingHost(host)
                logs.add(pingOut)
                if (finalSpokenText.isBlank()) {
                    finalSpokenText = if (pingOk) "होस्ट $host पिंग का उत्तर दे रहा है।" else "होस्ट $host तक नहीं पहुंचा जा सका।"
                }
            }

            action.contains("DNS") -> {
                val host = geminiResponse.parameters["host"] ?: "google.com"
                onProgress("Resolving DNS for $host...")
                val ips = NetworkController.dnsLookup(host)
                logs.add("DNS: ${ips.joinToString(", ")}")
                if (finalSpokenText.isBlank()) {
                    finalSpokenText = if (ips.isNotEmpty()) "$host का IP ${ips.first()} है।" else "DNS लुकअप असफल रहा।"
                }
            }

            action.contains("WIFI") || action.contains("SCAN") -> {
                onProgress("Scanning nearby WiFi networks...")
                val wifiList = NetworkController.scanNearbyWifi(context) { onProgress(it) }
                logs.add("Found ${wifiList.size} WiFi networks")
                val preview = wifiList.take(3).joinToString(", ") { it.ssid }
                finalSpokenText = if (finalSpokenText.isBlank()) {
                    "FACT: the Wi-Fi scan finished and found ${wifiList.size} networks: $preview"
                } else {
                    "$finalSpokenText. The Wi-Fi scan found ${wifiList.size} networks: $preview"
                }
            }

            else -> {
                onProgress("Fetching network interface and IP details...")
                val info = NetworkController.getNetworkDetails(context)
                logs.add("IP: ${info.localIp}, Public: ${info.publicIp}, Gateway: ${info.gateway}")
                if (finalSpokenText.isBlank()) {
                    finalSpokenText = "FACT: the local IP address is ${info.localIp} and the gateway is ${info.gateway}"
                }
            }
        }
        return finalSpokenText
    }

    private suspend fun dispatchDeviceModule(
        intentUpper: String,
        geminiResponse: JarvisCommandResponse,
        queryToProcess: String,
        apiKey: String,
        selectedModel: String,
        initialSpokenText: String,
        logs: MutableList<String>,
        onProgress: (String) -> Unit
    ): Pair<String, Boolean> {
        var finalSpokenText = initialSpokenText
        var execSuccess = true
        val action = geminiResponse.parameters["action"]?.lowercase() ?: intentUpper.lowercase()

        when {
            action.contains("alarm") || intentUpper.contains("ALARM") -> {
                val cancelRegex = Regex("CANCEL|DISMISS|DELETE|DISABLE|REMOVE|TURN_OFF|CLEAR|UNSET|STOP")
                val wantsCancel = cancelRegex.containsMatchIn(intentUpper) ||
                    cancelRegex.containsMatchIn(action.uppercase().replace("ALARM", "")) ||
                    geminiResponse.parameters["state"].equals("off", true)
                val out = if (wantsCancel) {
                    val viaScreen = if (RootCommandEngine.isRootAvailable())
                        com.example.engine.CoreActions.disableAlarmOnScreen(context, geminiBrain, apiKey, selectedModel, geminiResponse.parameters, queryToProcess, onProgress)
                    else null
                    viaScreen ?: com.example.engine.CoreActions.cancelAlarm(context, geminiResponse.parameters, queryToProcess)
                } else com.example.engine.CoreActions.alarm(context, geminiResponse.parameters, queryToProcess)
                execSuccess = out.success
                logs.addAll(out.logs)
                finalSpokenText = out.spoken
            }
            action.contains("timer") || intentUpper.contains("TIMER") -> {
                val timerCancel = Regex("CANCEL|DISMISS|DELETE|DISABLE|REMOVE|TURN_OFF|CLEAR|STOP")
                    .containsMatchIn(intentUpper + " " + action.uppercase())
                val out = if (timerCancel) com.example.engine.CoreActions.cancelTimer(context)
                    else com.example.engine.CoreActions.timer(context, geminiResponse.parameters, queryToProcess)
                execSuccess = out.success
                logs.addAll(out.logs)
                finalSpokenText = out.spoken
            }
            action.contains("volume") -> {
                val volAction = geminiResponse.parameters["level"] ?: geminiResponse.parameters["action"] ?: "up"
                val pct = geminiResponse.parameters["percent"]?.toIntOrNull()
                val res = DeviceController.setVolume(context, volAction, pct)
                logs.add(res.message)
                if (finalSpokenText.isBlank()) finalSpokenText = res.message
            }
            action.contains("brightness") -> {
                val pct = geminiResponse.parameters["percent"]?.toIntOrNull() ?: 70
                val res = DeviceController.setBrightness(pct)
                logs.add(res.message)
                if (finalSpokenText.isBlank()) finalSpokenText = res.message
            }
            action.contains("torch") || action.contains("flashlight") -> {
                val enable = if (action.contains("on")) true else if (action.contains("off")) false else null
                val res = DeviceController.toggleFlashlight(context, enable)
                logs.add(res.message)
                if (finalSpokenText.isBlank()) finalSpokenText = res.message
            }
            action.contains("bluetooth") -> {
                val enable = !action.contains("off") && !action.contains("disable")
                val res = DeviceController.toggleBluetooth(enable)
                logs.add(res.message)
                if (finalSpokenText.isBlank()) finalSpokenText = res.message
            }
            action.contains("wifi") -> {
                val enable = !action.contains("off") && !action.contains("disable")
                val res = DeviceController.toggleWiFi(enable)
                logs.add(res.message)
                if (finalSpokenText.isBlank()) finalSpokenText = res.message
            }
            action.contains("battery") || action.contains("metrics") || action.contains("status") -> {
                if (action.contains("saver") || action.contains("mode") || action.contains("on") || action.contains("off")) {
                    val enable = !action.contains("off")
                    val res = DeviceController.toggleBatterySaver(enable)
                    logs.add(res.message)
                    if (finalSpokenText.isBlank()) finalSpokenText = res.message
                } else {
                    val metrics = DeviceController.getSystemMetrics(context)
                    logs.add("Metrics: ${metrics.batteryPct}%, RAM: ${metrics.ramUsedMb}/${metrics.ramTotalMb}MB, Temp: ${metrics.thermalTempCelsius}°C")
                    finalSpokenText = metrics.summaryHindi
                }
            }
            action.contains("screenshot") -> {
                val res = DeviceController.takeScreenshot()
                logs.add(res.message)
                if (finalSpokenText.isBlank()) finalSpokenText = res.message
            }
            action.contains("close") || action.contains("stop") -> {
                val pkg = geminiResponse.target_app.ifBlank { geminiResponse.parameters["app"] ?: "" }
                val res = DeviceController.closeApp(pkg, context)
                logs.add(res.message)
                execSuccess = res.success
                if (finalSpokenText.isBlank() || !res.success) finalSpokenText = res.message
            }
            else -> {
                val targetApp = geminiResponse.target_app.ifBlank { geminiResponse.parameters["app"] ?: "" }
                if (targetApp.isNotBlank()) {
                    val res = DeviceController.openApp(context, targetApp)
                    logs.add(res.message)
                    if (finalSpokenText.isBlank()) finalSpokenText = res.message
                } else {
                    val res = IntentExecutionLayer.execute(context, geminiResponse)
                    logs.addAll(res.details)
                }
            }
        }
        return Pair(finalSpokenText, execSuccess)
    }
}
