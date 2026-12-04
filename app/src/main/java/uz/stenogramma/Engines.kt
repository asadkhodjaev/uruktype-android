package uz.stenogramma

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import org.json.JSONArray
import org.json.JSONObject
import java.nio.FloatBuffer

interface SpeechEngine : AutoCloseable {
    fun decode(samples: FloatArray): String
    companion object {
        fun create(c: Context, lang: String): SpeechEngine = when(lang) {
            "ru" -> RussianEngine(c)
            "uz" -> UzbekEngine(c)
            else -> error("Неизвестный язык")
        }
    }
}

/** Russian NeMo CTC adapter derived from ProtocolVoice, Apache-2.0.
 * Adapted to bounded chunks, independent modules and explicit resource cleanup.
 * https://github.com/conwerter1/protocolvoice/blob/3e0b436a37da32265a0ae6b0f315c76ad793ab07/app/src/main/java/app/protocolvoice/asr/AsrService.kt */
class RussianEngine(c: Context): SpeechEngine {
    private val recognizer = OfflineRecognizer(config=OfflineRecognizerConfig(
        featConfig=FeatureConfig(sampleRate=RATE, featureDim=64),
        modelConfig=OfflineModelConfig(
            nemo=OfflineNemoEncDecCtcModelConfig(model=Store.model(c,"ru").absolutePath),
            tokens=Store.asset(c,"ru-tokens.txt").absolutePath,
            numThreads=4, debug=false, provider="cpu", modelType="nemo_ctc"
        ), decodingMethod="greedy_search"))
    override fun decode(samples: FloatArray): String {
        val stream=recognizer.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate=RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally { stream.release() }
    }
    override fun close() { recognizer.release() }
}

/** Ovoz's documented two-stage ONNX interface, separate from Sherpa. */
class UzbekEngine(c: Context): SpeechEngine {
    private val env=OrtEnvironment.getEnvironment()
    private val vocab: List<String> = readVocab(Store.asset(c,"uz-tokens.json").readText())
    private val features: OrtSession
    private val ctc: OrtSession
    init {
        check(vocab.size==59) {"Неверный словарь Ovoz"}
        val pair = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(4)
            options.setInterOpNumThreads(1)
            val front=env.createSession(Store.asset(c,"uz-features.onnx").absolutePath, options)
            try {
                front to env.createSession(Store.model(c,"uz").absolutePath, options)
            } catch (e: Throwable) { front.close(); throw e }
        }
        features=pair.first
        ctc=pair.second
    }
    override fun decode(samples: FloatArray): String {
        OnnxTensor.createTensor(env,FloatBuffer.wrap(samples),longArrayOf(1,samples.size.toLong())).use { audio ->
            features.run(mapOf("audio" to audio)).use { front ->
                val f=front.get("features").get() as OnnxTensor
                val length=front.get("length").get() as OnnxTensor
                ctc.run(mapOf("features" to f,"feature_lengths" to length)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val logits=(result.get("log_probs").get().value as Array<Array<FloatArray>>)[0]
                    val raw=result.get("encoded_lengths").get().value
                    val steps=when(raw) { is LongArray -> raw[0].toInt(); is IntArray -> raw[0]; else -> error("Unexpected encoded_lengths") }
                    return Ctc.decode(logits, steps, vocab)
                }
            }
        }
    }
    override fun close() { try { ctc.close() } finally { features.close() } }
    companion object {
        fun readVocab(text: String): List<String> {
            val clean=text.trim()
            if(clean.startsWith("[")) { val arr=JSONArray(clean); return List(arr.length()) { arr.getString(it) } }
            val obj=JSONObject(clean)
            for(key in listOf("tokens","vocab","characters","labels")) {
                val arr=obj.optJSONArray(key)
                if(arr!=null) return List(arr.length()) { arr.getString(it) }
            }
            if(obj.has("0")) return List(obj.length()) { obj.getString(it.toString()) }
            val entries=obj.keys().asSequence().map { it to obj.getInt(it) }.toList()
            return entries.sortedBy { it.second }.map { it.first }
        }
    }
}
