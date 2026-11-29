package com.foyerlauncher.foyer.ai.engine

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInference.LlmInferenceOptions
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession.LlmInferenceSessionOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The chat template the downloaded model was trained with. */
enum class ChatTemplate {
    /** Gemma: a single user turn, no system role. */
    GEMMA,

    /** ChatML (Qwen): instructions and examples ride in a system turn, the input alone in user. */
    CHATML,
    ;

    companion object {
        /**
         * Detects the template from the model's download URL. Falls back to
         * Gemma framing for anything that names neither family — logged,
         * since a wrong guess here reproduces the exact "model treats the
         * prompt's own examples as the live query" failure mode a correct
         * template exists to prevent, and Foyer is bring-your-own-model: any
         * URL the user pastes is a candidate, not just Gemma/Qwen's own.
         */
        fun fromUrl(url: String): ChatTemplate =
            when {
                url.contains("qwen", ignoreCase = true) -> CHATML
                url.contains("gemma", ignoreCase = true) -> GEMMA
                else -> {
                    Log.w(AI_TAG, "llm: model URL names neither Gemma nor Qwen ($url) — defaulting to Gemma framing, which may be wrong")
                    GEMMA
                }
            }
    }
}

/**
 * On-device text generation via MediaPipe LLM Inference, backed by whatever
 * `.task` model the user downloaded (Qwen, Gemma, …) — fully local, no network
 * at inference time.
 *
 * Two generation paths:
 *  - [generate] (one-shot): wraps the whole prompt in the chat template and
 *    generates. Simple, always correct.
 *  - [generate] (prefix/suffix): KV **prefix-cache** — the stable preamble is
 *    prefilled into a base session once, then each turn clones that session and
 *    only processes the variable suffix, skipping re-prefill of the (~500-token)
 *    preamble. Falls back to the one-shot path on any failure, so it can never
 *    regress correctness; flip [PREFIX_CACHE] off to disable entirely.
 */
class LlmEngine(
    context: Context,
    private val modelPath: String,
    private val template: ChatTemplate = ChatTemplate.GEMMA,
) {
    private val appContext = context.applicationContext

    private val llm: LlmInference by lazy {
        val options =
            LlmInferenceOptions
                .builder()
                .setModelPath(modelPath)
                .setMaxTopK(64)
                .setMaxTokens(MAX_TOKENS)
                .build()
        LlmInference.createFromOptions(appContext, options)
    }

    // Base session holding the prefilled preamble, keyed by the preamble text.
    private var cachedPrefix: String? = null
    private var baseSession: LlmInferenceSession? = null

    fun modelExists(): Boolean = File(modelPath).exists()

    /** Warms up the model (loads weights); returns whether it's usable. */
    suspend fun prepare(): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { llm }.fold(
                {
                    Log.d(AI_TAG, "llm: loaded $modelPath")
                    true
                },
                {
                    Log.w(AI_TAG, "llm load FAILED: ${it.message}", it)
                    false
                },
            )
        }

    /** One-shot generation over a full prompt. */
    suspend fun generate(prompt: String): String? = withContext(Dispatchers.IO) { generateOneShot(wrapUserOnly(prompt)) }

    /**
     * Prefix-cached generation: [prefix] is the stable preamble (prefilled once
     * and reused), [suffix] is the per-turn variable part. Falls back to one-shot
     * over `prefix + suffix` if the session path throws.
     */
    suspend fun generate(
        prefix: String,
        suffix: String,
    ): String? =
        withContext(Dispatchers.IO) {
            if (PREFIX_CACHE) {
                runCatching { generateCached(prefix, suffix) }
                    .onFailure { Log.w(AI_TAG, "llm prefix-cache failed → one-shot fallback: ${it.message}") }
                    .getOrNull()
                    ?: generateOneShot(wrap(prefix, suffix))
            } else {
                generateOneShot(wrap(prefix, suffix))
            }
        }

    /**
     * Template-correct framing. For ChatML the instruction preamble goes in a
     * *system* turn and the input alone in *user* — the structural fix that
     * stops a small model from treating prompt examples as the query.
     */
    private fun wrap(
        prefix: String,
        suffix: String,
    ): String =
        when (template) {
            ChatTemplate.GEMMA -> "<start_of_turn>user\n$prefix$suffix<end_of_turn>\n<start_of_turn>model\n"
            ChatTemplate.CHATML ->
                "<|im_start|>system\n$prefix<|im_end|>\n<|im_start|>user\n$suffix<|im_end|>\n<|im_start|>assistant\n"
        }

    private fun wrapUserOnly(prompt: String): String =
        when (template) {
            ChatTemplate.GEMMA -> "<start_of_turn>user\n$prompt<end_of_turn>\n<start_of_turn>model\n"
            ChatTemplate.CHATML -> "<|im_start|>user\n$prompt<|im_end|>\n<|im_start|>assistant\n"
        }

    private fun generateCached(
        prefix: String,
        suffix: String,
    ): String? {
        val (wrappedPrefix, suffixTail) =
            when (template) {
                ChatTemplate.GEMMA ->
                    "<start_of_turn>user\n$prefix" to "$suffix<end_of_turn>\n<start_of_turn>model\n"
                ChatTemplate.CHATML ->
                    "<|im_start|>system\n$prefix<|im_end|>\n<|im_start|>user\n" to "$suffix<|im_end|>\n<|im_start|>assistant\n"
            }
        if (!fitsBudget(wrappedPrefix + suffixTail)) return null
        if (cachedPrefix != wrappedPrefix || baseSession == null) {
            baseSession?.let { runCatching { it.close() } }
            baseSession =
                LlmInferenceSession.createFromOptions(llm, sessionOptions()).apply {
                    addQueryChunk(wrappedPrefix) // prefill the preamble once
                }
            cachedPrefix = wrappedPrefix
            Log.d(AI_TAG, "llm: prefilled preamble (${prefix.length} chars) into base session")
        }
        val work = baseSession!!.cloneSession() // reuse the preamble's KV cache
        return try {
            work.addQueryChunk(suffixTail)
            work.generateResponse()?.clean()
        } finally {
            runCatching { work.close() }
        }
    }

    /**
     * One-shot through a throwaway session so decoding is (near-)greedy — the
     * raw engine call has no temperature control and samples at its default,
     * which made classification and pair extraction visibly random.
     */
    private fun generateOneShot(formatted: String): String? {
        if (!fitsBudget(formatted)) return null
        return runCatching {
            val session = LlmInferenceSession.createFromOptions(llm, sessionOptions())
            try {
                session.addQueryChunk(formatted)
                session.generateResponse()?.clean()
            } finally {
                runCatching { session.close() }
            }
        }.onFailure { Log.w(AI_TAG, "llm session generate failed → raw fallback: ${it.message}") }
            .getOrNull()
            ?: runCatching { llm.generateResponse(formatted) }
                .onFailure { Log.w(AI_TAG, "llm generate FAILED: ${it.message}", it) }
                .getOrNull()
                ?.clean()
    }

    /**
     * The crash gate: a prompt whose tokens (plus generation headroom) exceed
     * [MAX_TOKENS] must never reach prefill — overflowing the static KV cache
     * fails inside MediaPipe's native graph (GATHER_ND out of bounds), and its
     * JNI layer then aborts the whole process rather than throwing. Refusing
     * here returns null, which every caller already treats as "model didn't
     * answer" and degrades gracefully.
     */
    private fun fitsBudget(formatted: String): Boolean {
        // Native tokenizer when available; JSON-heavy prompts run ~3 chars/token,
        // so the fallback estimate stays pessimistic rather than optimistic.
        val tokens = runCatching { llm.sizeInTokens(formatted) }.getOrElse { formatted.length / 3 }
        val fits = tokens + OUTPUT_HEADROOM <= MAX_TOKENS
        if (!fits) {
            Log.w(AI_TAG, "llm: prompt ~$tokens tokens + $OUTPUT_HEADROOM headroom exceeds $MAX_TOKENS — refused, not generating")
        }
        return fits
    }

    // topK=1 is greedy decoding — the temperature value is then irrelevant,
    // but 0.2 keeps the raw fallback calm too.
    private fun sessionOptions(): LlmInferenceSessionOptions =
        LlmInferenceSessionOptions
            .builder()
            .setTopK(1)
            .setTemperature(0.2f)
            .build()

    /** Strips the stop token and any leaked chat-control tokens (both templates). */
    private fun String.clean(): String =
        substringBefore("<end_of_turn>")
            .substringBefore("<|im_end|>")
            .replace("<start_of_turn>", "")
            .replace("<|im_start|>assistant\n", "")
            .replace("<|im_start|>", "")
            .replace("<eos>", "")
            .replace("<|endoftext|>", "")
            .trim()

    fun close() {
        runCatching { baseSession?.close() }
        runCatching { llm.close() }
    }

    companion object {
        /**
         * Kill-switch for the KV prefix-cache. Disabled: on-device testing showed
         * cloned sessions leaked KV state across turns (a message request echoed the
         * previous answer verbatim) with no latency benefit. Kept behind the flag so
         * the session path can be revisited with correct clone semantics later.
         */
        private const val PREFIX_CACHE = false

        /** Engine KV-cache size: input + output tokens combined. */
        private const val MAX_TOKENS = 2048

        /** Tokens reserved for the reply when checking a prompt against [MAX_TOKENS]. */
        private const val OUTPUT_HEADROOM = 256
    }
}
