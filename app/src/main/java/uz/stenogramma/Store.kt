package uz.stenogramma

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class Module(val id: String, val title: String, val description: String, val bytes: Long, val sha: String, val url: String)
object Store {
    fun records(c: Context) = File(c.filesDir, "records").apply { mkdirs() }
    private fun models(c: Context) = File(c.filesDir, "models").apply { mkdirs() }
    fun model(c: Context, id: String) = File(models(c), "$id.onnx")
    fun textFor(wav: File) = File(wav.parentFile, wav.nameWithoutExtension + ".txt")
    fun checkpoint(wav: File) = File(wav.parentFile, wav.nameWithoutExtension + ".checkpoint")
    fun modules(c: Context): List<Module> {
        val data = JSONObject(c.assets.open("models/catalog.json").bufferedReader().use { it.readText() })
        return listOf(Triple("ru","Русский","GigaAM-v3 · INT8"), Triple("uz","O‘zbekcha","Ovoz STT v1 · INT8"), Triple("speaker","Голоса","CAM++ · экспериментально")).map { (id,title,desc) ->
            val j = data.getJSONObject(id)
            Module(id,title,desc,j.getLong("bytes"),j.getString("sha256"),j.getString("url"))
        }
    }
    fun installed(c: Context, m: Module): Boolean = model(c,m.id).length() == m.bytes &&
        File(models(c), "${m.id}.verified").takeIf { it.isFile }?.readText() == m.sha
    fun installed(c: Context,id: String) = installed(c,modules(c).first { it.id == id })
    fun asset(c: Context,name: String): File {
        val f = File(models(c),name)
        if (!f.exists()) {
            val tmp=File(f.path+".part")
            c.assets.open("models/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.renameTo(f))
        }
        return f
    }
    fun install(c: Context, m: Module, uri: Uri, onProgress: (Int)->Unit) {
        val dst = model(c,m.id)
        val tmp = File(dst.path + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        try {
            check(models(c).usableSpace > m.bytes + 32_000_000) {"Недостаточно свободного места"}
            c.contentResolver.openInputStream(uri)!!.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buffer=ByteArray(256*1024)
                    while (true) {
                        val n=input.read(buffer)
                        if(n<0) break
                        size+=n
                        check(size<=m.bytes) {"Выбран не тот файл модели"}
                        digest.update(buffer,0,n)
                        out.write(buffer,0,n)
                        onProgress((size*100/m.bytes).toInt())
                    }
                    out.fd.sync()
                }
            }
            check(size==m.bytes) {"Файл неполный или от другой модели"}
            val sha = digest.digest().joinToString("") {"%02x".format(it.toInt() and 255)}
            check(sha == m.sha) {"Контрольная сумма не совпала"}
            check(tmp.renameTo(dst)) {"Не удалось установить модуль"}
            File(models(c),"${m.id}.verified").writeText(m.sha)
        } finally { tmp.delete() }
    }
    fun atomicText(file: File, value: String) {
        val tmp=File(file.path+".tmp")
        FileOutputStream(tmp).use { it.write(value.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        check(tmp.renameTo(file)) {"Ошибка сохранения текста"}
    }
}
