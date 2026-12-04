package uz.stenogramma

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

const val RATE = 16000
const val MAX_SECONDS = 60 * 60

data class Line(val start: Double, val end: Double, val lang: String, val text: String, val speaker: Int = 0)
data class Turn(val start: Double, val end: Double, val speaker: Int)

/** WAV: 16 кГц, моно, 16 бит. */
object Wav {
    const val HEADER = 44

    fun header(dataBytes: Int): ByteArray {
        val b = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        b.putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(dataBytes)
        return b.array()
    }

    /** По фактической длине файла, чтобы читалась и прерванная запись. */
    fun sampleCount(file: File): Int = ((file.length() - HEADER).coerceAtLeast(0) / 2).toInt()

    fun read(file: File, from: Int, count: Int): FloatArray {
        val out = FloatArray(count)
        val buf = ByteArray(1 shl 16)
        RandomAccessFile(file, "r").use { f ->
            f.seek(HEADER + from * 2L)
            var done = 0
            while (done < count) {
                val bytes = minOf(buf.size, (count - done) * 2)
                f.readFully(buf, 0, bytes)
                val s = ByteBuffer.wrap(buf, 0, bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (s.hasRemaining()) out[done++] = s.get() / 32768f
            }
        }
        return out
    }
}

object Audio {
    fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Float {
        if (to <= from) return 0f
        var sum = 0.0
        for (i in from until to) sum += (x[i] * x[i]).toDouble()
        return sqrt(sum / (to - from)).toFloat()
    }

    /** Где разрезать окно: самое тихое место (0,2 с) между minLen и концом окна. */
    fun cutPoint(window: FloatArray, minLen: Int): Int {
        val frame = RATE / 5
        var best = window.size
        var bestRms = Float.MAX_VALUE
        var i = minLen
        while (i + frame <= window.size) {
            val r = rms(window, i, i + frame)
            if (r < bestRms) { bestRms = r; best = i + frame / 2 }
            i += frame / 2
        }
        return best
    }
}

object Transcript {
    fun clock(seconds: Double): String {
        val s = seconds.toInt()
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    }

    /** Каждой строке назначается говорящий с наибольшим пересечением; номера по порядку появления. */
    fun assignSpeakers(lines: List<Line>, turns: List<Turn>): List<Line> {
        if (turns.isEmpty()) return lines
        val numbers = HashMap<Int, Int>()
        return lines.map { line ->
            val overlap = HashMap<Int, Double>()
            for (t in turns) {
                val o = minOf(line.end, t.end) - maxOf(line.start, t.start)
                if (o > 0) overlap.merge(t.speaker, o, Double::plus)
            }
            val raw = overlap.maxByOrNull { it.value }?.key ?: turns.minByOrNull {
                maxOf(it.start - line.end, line.start - it.end)
            }!!.speaker
            line.copy(speaker = numbers.getOrPut(raw) { numbers.size + 1 })
        }
    }

    fun render(title: String, duration: Double, lines: List<Line>, note: String): String {
        val sb = StringBuilder()
        sb.append("Расшифровка записи: ").append(title).append('\n')
        sb.append("Длительность: ").append(clock(duration)).append('\n')
        sb.append("Распознано на устройстве автоматически, текст нужно сверить с аудио.\n")
        if (note.isNotEmpty()) sb.append(note).append('\n')
        var i = 0
        while (i < lines.size) {
            val first = lines[i]
            val text = StringBuilder(first.text.trim())
            var j = i + 1
            while (j < lines.size && lines[j].speaker == first.speaker &&
                lines[j].lang == first.lang && lines[j].end - first.start <= 20) {
                text.append(' ').append(lines[j].text.trim())
                j++
            }
            sb.append("\n[").append(clock(first.start)).append("] ")
            if (first.speaker > 0) sb.append("Блок ").append(first.speaker / 100 + 1).append(", голос ").append(first.speaker % 100).append(' ')
            sb.append('(').append(first.lang).append("): ").append(text).append('\n')
            i = j
        }
        return sb.toString()
    }
}

object Ctc {
    fun decode(logits: Array<FloatArray>, steps: Int, vocab: List<String>): String {
        val blank = vocab.size
        var previous = -1
        val output = StringBuilder()
        for (i in 0 until steps.coerceIn(0,logits.size)) {
            val row = logits[i]
            require(row.size == blank+1) {"Неверное число токенов"}
            var best=0
            for (j in 1 until row.size) if(row[j]>row[best]) best=j
            if(best!=blank && best!=previous) output.append(vocab[best])
            previous=best
        }
        return output.toString().trim()
    }
}

/** Cyrillic conversion is optional, deterministic; original Latin transcript remains intact. */
object UzbekScript {
    private val letters = mapOf(
        "o‘" to "ў", "g‘" to "ғ", "sh" to "ш", "ch" to "ч", "yo" to "ё", "yu" to "ю", "ya" to "я",
        "a" to "а", "b" to "б", "d" to "д", "e" to "е", "f" to "ф", "g" to "г", "h" to "ҳ", "i" to "и",
        "j" to "ж", "k" to "к", "l" to "л", "m" to "м", "n" to "н", "o" to "о", "p" to "п", "q" to "қ",
        "r" to "р", "s" to "с", "t" to "т", "u" to "у", "v" to "в", "x" to "х", "y" to "й", "z" to "з", "‘" to "ъ"
    )
    fun toCyrillic(text: String): String {
        val normalized=text.replace('’','‘').replace('ʻ','‘').replace('ʼ','‘').replace('\'','‘')
        val out=StringBuilder()
        var i=0
        while(i<normalized.length) {
            val pair=normalized.substring(i,minOf(i+2,normalized.length))
            val value=letters[pair.lowercase()] ?: letters[normalized[i].lowercaseChar().toString()]
            val length=if(pair.length==2&&letters.containsKey(pair.lowercase())) 2 else 1
            if(value==null) out.append(normalized[i]) else {
                val replacement=if(normalized[i].lowercaseChar()=='e' && (i==0||!normalized[i-1].isLetter())) "э" else value
                out.append(if(normalized[i].isUpperCase()) replacement.uppercase() else replacement)
            }
            i+=length
        }
        return out.toString()
    }
}
