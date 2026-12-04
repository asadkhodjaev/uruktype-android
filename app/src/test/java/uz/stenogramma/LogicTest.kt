package uz.stenogramma
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LogicTest {
    @Test fun ctcCollapsesRepeatsAndBlank() {
        val row = { id:Int -> FloatArray(3){ if(it==id) 1f else -1f } }
        val x=arrayOf(row(0),row(0),row(2),row(0),row(1),row(2),row(1))
        assertEquals("aabb",Ctc.decode(x,x.size,listOf("a","b")))
        assertEquals("aa",Ctc.decode(x,4,listOf("a","b")))
    }
    @Test fun waveReadBounded() {
        val f=File.createTempFile("recording",".wav")
        try {
            f.writeBytes(Wav.header(8)+byteArrayOf(0,0,0,64,0,-128,0,0))
            assertEquals(4,Wav.sampleCount(f))
            assertArrayEquals(floatArrayOf(0.5f,-1f),Wav.read(f,1,2),0.0001f)
        } finally { f.delete() }
    }
    @Test fun sixtyMinuteLimit() {
        assertEquals(3600,MAX_SECONDS)
        assertEquals(115200000,MAX_SECONDS*RATE*2)
        assertEquals("01:00:00",Transcript.clock(MAX_SECONDS.toDouble()))
    }
    @Test fun silenceCutNeverEmpty() {
        assertTrue(Audio.cutPoint(FloatArray(20*RATE),12*RATE) in 12*RATE..20*RATE)
    }
    @Test fun cyrillicPreservesCase() {
        assertEquals("Ўзбекистон",UzbekScript.toCyrillic("O‘zbekiston"))
        assertEquals("шахс",UzbekScript.toCyrillic("shaxs"))
    }
}
