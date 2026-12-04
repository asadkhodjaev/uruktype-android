package uz.stenogramma

import android.annotation.SuppressLint
import android.app.Service
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

class TranscribeService : Service() {
    companion object {
        const val STOP = "uz.stenogramma.pro.STOP_TRANSCRIBE"
        const val FILE = "file"
        const val LANGUAGE = "language"
        const val SPEAKERS = "speakers"
        @Volatile var running = false
        @Volatile var status = ""
        @Volatile var progress = 0
        @Volatile var activeFile = ""
    }
    @Volatile private var cancelled = false
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if(intent?.action==STOP) {
            cancelled=true; status="Остановка после текущего фрагмента…"
            if(!running) stopSelf()
            return START_NOT_STICKY
        }
        if(running) return START_NOT_STICKY
        val path=intent?.getStringExtra(FILE) ?: run { stopSelf(); return START_NOT_STICKY }
        val lang=intent.getStringExtra(LANGUAGE) ?: "ru"
        val speakers=intent.getBooleanExtra(SPEAKERS,false)
        startForeground(2,Notify.build(this,"Загрузка языкового модуля",Intent(this,javaClass).setAction(STOP)), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        running=true; cancelled=false; progress=0; activeFile=path; status="Загрузка модели • $lang…"
        thread { work(File(path),lang,speakers) }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelled=true
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() { cancelled=true; super.onDestroy() }
    private fun report(msg:String,pct:Int) {
        status=msg; progress=pct
        getSystemService(NotificationManager::class.java).notify(2,Notify.build(this,msg,Intent(this,javaClass).setAction(STOP)))
    }
    @SuppressLint("WakelockTimeout")
    private fun work(wav:File,lang:String,speakers:Boolean) {
        val lock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"stenogrammapro:recognize")
        try {
            lock.acquire()
            check(wav.canonicalFile.parentFile==Store.records(this).canonicalFile) {"Недопустимый файл"}
            check(Store.installed(this,lang)) {"Установите языковой модуль"}
            val total=Wav.sampleCount(wav)
            check(total in 1..(MAX_SECONDS*RATE)) {"Запись должна быть от 0 до 60 минут"}
            val duration=total.toDouble()/RATE
            val out=Store.textFor(wav)
            val cp=Store.checkpoint(wav)
            val lines=ArrayList<Line>()
            var pos=0
            if(cp.isFile) runCatching {
                val j=JSONObject(cp.readText())
                if(j.getString("lang")==lang && j.getLong("size")==wav.length() && j.getLong("modified")==wav.lastModified()) {
                    val arr=j.getJSONArray("lines")
                    val saved=ArrayList<Line>()
                    for(i in 0 until arr.length()) {
                        val l=arr.getJSONArray(i); saved.add(Line(l.getDouble(0),l.getDouble(1),lang,l.getString(2)))
                    }
                    pos=j.getInt("pos").coerceIn(0,total); lines.addAll(saved)
                }
            }
            fun savePartial() {
                val arr=JSONArray()
                lines.forEach { arr.put(JSONArray().put(it.start).put(it.end).put(it.text)) }
                Store.atomicText(cp,JSONObject().put("lang",lang).put("size",wav.length()).put("modified",wav.lastModified()).put("pos",pos).put("lines",arr).toString())
                Store.atomicText(out,Transcript.render(wav.nameWithoutExtension,duration,lines,"Черновик: обработано ${Transcript.clock(pos.toDouble()/RATE)} из ${Transcript.clock(duration)}."))
            }
            if(pos<total) SpeechEngine.create(this,lang).use { engine ->
                while(pos<total&&!cancelled) {
                    val pct=(pos*100L/total).toInt()
                    report("Распознавание • $pct% • ${Transcript.clock(pos.toDouble()/RATE)}",pct)
                    var window=Wav.read(wav,pos,minOf(20*RATE,total-pos))
                    if(pos+window.size<total) window=window.copyOf(Audio.cutPoint(window,12*RATE))
                    val start=pos.toDouble()/RATE
                    val end=(pos+window.size).toDouble()/RATE
                    if(Audio.rms(window)>=0.0015f) {
                        val text=engine.decode(if(window.size<RATE) window.copyOf(RATE) else window)
                        if(text.isNotBlank()) lines.add(Line(start,end,lang,text))
                    }
                    pos+=window.size
                    savePartial()
                }
            }
            if(cancelled) { status="Остановлено • текст сохранён, можно продолжить"; return }
            Store.atomicText(out,Transcript.render(wav.nameWithoutExtension,duration,lines,if(lines.isEmpty()) "Речь не распознана." else ""))
            cp.delete()
            if(speakers&&Store.installed(this,"speaker")) {
                try {
                    val seg=Store.asset(this,"segmentation.onnx")
                    val emb=Store.model(this,"speaker")
                    val marked=ArrayList<Line>()
                    val block=5*60*RATE
                    var start=0
                    var blockNo=0
                    while(start<total&&!cancelled) {
                        val end=minOf(start+block,total)
                        report("Текст готов • голоса, блок ${blockNo+1}",100)
                        val turns=Diarizer.run(seg,emb,Wav.read(wav,start,end-start),0)
                            .map { Turn(it.start+start.toDouble()/RATE,it.end+start.toDouble()/RATE,it.speaker) }
                        val a=lines.filter { it.start>=start.toDouble()/RATE && it.start<end.toDouble()/RATE }
                        marked.addAll(Transcript.assignSpeakers(a,turns).map { if(it.speaker>0) it.copy(speaker=blockNo*100+it.speaker) else it })
                        start=end; blockNo++
                    }
                    if(!cancelled) Store.atomicText(out,Transcript.render(wav.nameWithoutExtension,duration,marked,
                        "Голоса определены приблизительно внутри пятиминутных блоков. Номера между блоками не сопоставляются."))
                } catch(e:Throwable) { status="Текст готов • разметка голосов не удалась: ${e.message}"; return }
            }
            status=if(cancelled) "Текст готов • разметка голосов отменена" else "Готово • ${lines.size} фрагментов"
            progress=100
        } catch(e:Throwable) { status="Ошибка: ${e.message ?: e.javaClass.simpleName}. Сохранённые фрагменты не удалены." }
        finally {
            if(lock.isHeld) lock.release()
            running=false; activeFile=""
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
    }
}
