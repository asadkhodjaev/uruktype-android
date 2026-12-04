package uz.stenogramma

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val handler=Handler(Looper.getMainLooper())
    private val bg=Color.rgb(241,246,245)
    private val ink=Color.rgb(20,44,58)
    private val accent=Color.rgb(0,117,91)
    private val soft=Color.rgb(221,239,233)
    private var files=emptyList<File>()
    private var modules=emptyList<Module>()
    private var moduleRows=mutableListOf<Triple<Module,TextView,Button>>()
    private lateinit var recordings:Spinner
    private lateinit var language:RadioGroup
    private lateinit var record:Button
    private lateinit var transcribe:Button
    private lateinit var status:TextView
    private lateinit var timer:TextView
    private lateinit var progress:ProgressBar
    private lateinit var speakers:CheckBox
    private lateinit var preview:Button
    private lateinit var share:Button
    private lateinit var play:Button
    private lateinit var remove:Button
    private lateinit var export:Button
    private lateinit var importAudio:Button
    private var player:MediaPlayer?=null
    private var pendingSave:File?=null
    @Volatile private var importing=false
    @Volatile private var importStatus=""
    private val poll=object:Runnable { override fun run() { refresh(); handler.postDelayed(this,750) } }
    private fun dp(x:Int)=(x*resources.displayMetrics.density+0.5f).toInt()
    private fun rounded(color:Int, radius:Int=18)=GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
    private fun label(text:String,size:Float=15f,color:Int=ink,bold:Boolean=false)=TextView(this).apply {
        this.text=text; textSize=size; setTextColor(color); if(bold) setTypeface(typeface,Typeface.BOLD)
    }
    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun add(parent:LinearLayout,v:View,top:Int=0) { parent.addView(v,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(top) }) }
    private fun panel(parent:LinearLayout):LinearLayout=column().apply { background=rounded(Color.WHITE); setPadding(dp(18),dp(16),dp(18),dp(16)); add(parent,this,14) }
    private fun button(text:String,primary:Boolean=false,action:()->Unit)=Button(this).apply {
        this.text=text; isAllCaps=false; textSize=14f; minHeight=dp(48); setTextColor(if(primary) Color.WHITE else ink)
        background=rounded(if(primary) accent else soft,14); setPadding(dp(12),dp(8),dp(12),dp(8)); setOnClickListener { action() }
    }
    private fun row(p:LinearLayout,vararg buttons:Button) {
        val layout=LinearLayout(this)
        buttons.forEachIndexed { i,b -> layout.addView(b,LinearLayout.LayoutParams(0,-2,1f).apply{ if(i>0) leftMargin=dp(8) }) }
        add(p,layout,9)
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        window.statusBarColor=bg; window.navigationBarColor=bg
        window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val scroll=ScrollView(this).apply { setBackgroundColor(bg); isFillViewport=true }
        val root=column().apply { setPadding(dp(18),dp(18),dp(18),dp(24)) }
        scroll.addView(root); setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { v,insets ->
            val b=insets.getInsets(WindowInsets.Type.systemBars()); v.setPadding(b.left,b.top,b.right,b.bottom); insets
        }
        add(root,label("СТЕНОГРАММА  /  PRO",12f,accent,true))
        add(root,label("Совещания",32f,ink,true),5)
        add(root,label("Локальная расшифровка • без интернета",14f,ink),4)
        val rec=panel(root); rec.background=rounded(ink)
        add(rec,label("ДИКТОФОН",12f,Color.rgb(125,220,183),true))
        timer=label("00:00:00",36f,Color.WHITE,true); add(rec,timer,6)
        add(rec,label("До 60 минут • запись при выключенном экране",13f,Color.WHITE),4)
        record=button("●  Начать запись",true){ toggleRecord() }; add(rec,record,14)
        val task=panel(root); add(task,label("Расшифровка",21f,ink,true))
        recordings=Spinner(this); add(task,recordings,10)
        val heading=label("Язык записи",13f,ink,true); add(task,heading,12)
        language=RadioGroup(this).apply { orientation=RadioGroup.HORIZONTAL }
        for((id,name) in listOf(101 to "Русский",102 to "O‘zbekcha")) {
            language.addView(RadioButton(this).apply { this.id=id; text=name; setTextColor(ink); buttonTintList=ColorStateList.valueOf(accent) })
        }
        language.check(if(getPreferences(0).getString("lang","ru")=="uz")102 else 101)
        language.setOnCheckedChangeListener { _,id -> getPreferences(0).edit().putString("lang",if(id==102)"uz" else "ru").apply(); refresh() }
        add(task,language,2)
        speakers=CheckBox(this).apply { text="Различать голоса (экспериментально)"; setTextColor(ink); buttonTintList=ColorStateList.valueOf(accent) }; add(task,speakers,4)
        transcribe=button("Расшифровать",true){ toggleTranscribe() }; add(task,transcribe,10)
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { max=100; progressTintList=ColorStateList.valueOf(accent) }; add(task,progress,8)
        status=label("Выберите запись и язык",13f); add(task,status,4)
        preview=button("Текст"){ withText { showText(it) } }; share=button("В ChatGPT",true){ withText { shareText(it) } }; row(task,preview,share)
        play=button("Прослушать"){ togglePlay() }; export=button("Сохранить TXT"){ withText { saveAs(it) } }; row(task,play,export)
        importAudio=button("Импорт WAV"){ pick(30) }; remove=button("Удалить"){ deleteRecording() }; row(task,importAudio,remove)
        recordings.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){ stopPlay(); refresh() }
        }
        val models=panel(root); add(models,label("Языковые модули",21f,ink,true))
        add(models,label("Установите только нужные. Скачивание через браузер; само приложение не имеет доступа к сети.",13f),7)
        modules=Store.modules(this)
        modules.forEachIndexed { i,m ->
            val line=label("",14f,ink,true); add(models,line,14)
            val b=button("Установить"){ moduleDialog(i,m) }; add(models,b,6)
            moduleRows.add(Triple(m,line,b))
        }
        add(root,label("Аудио остаётся на устройстве. Отправка текста — только вручную.\nВерсия 1.0 alpha 1",12f,ink),17)
        refresh()
    }
    private fun selected()=files.getOrNull(recordings.selectedItemPosition)
    private fun lang()=if(language.checkedRadioButtonId==102)"uz" else "ru"
    override fun onResume(){ super.onResume(); handler.removeCallbacks(poll); handler.post(poll) }
    override fun onPause(){ handler.removeCallbacks(poll); super.onPause() }
    override fun onDestroy(){ stopPlay(); super.onDestroy() }
    private fun refresh(){
        if(!::recordings.isInitialized) return
        val recording=RecordService.recording
        val busy=TranscribeService.running
        val list=Store.records(this).listFiles { f -> f.extension=="wav"&&f.length()>44 }
            ?.filterNot { recording && System.currentTimeMillis()-it.lastModified()<12_000 }
            ?.sortedByDescending { it.name } ?: emptyList()
        if(list!=files){
            val old=selected(); files=list
            recordings.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,
                if(files.isEmpty()) listOf("Нет записей") else files.map { "${it.nameWithoutExtension}  •  ${Transcript.clock(Wav.sampleCount(it).toDouble()/RATE)}" })
            recordings.setSelection(if(old==null)0 else maxOf(0,files.indexOf(old)))
        } else if(recordings.adapter==null) recordings.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("Нет записей"))
        timer.text=Transcript.clock(RecordService.seconds.toDouble())
        record.text=if(recording)"■  Остановить запись" else "●  Начать запись"
        record.isEnabled=recording||(!busy&&!importing)
        val file=selected()
        val hasText=file?.let { Store.textFor(it).isFile }==true
        val module=modules.firstOrNull { it.id==lang() }
        transcribe.text=if(busy)"Остановить" else if(file?.let { Store.checkpoint(it).isFile }==true)"Продолжить расшифровку" else "Расшифровать"
        transcribe.isEnabled=busy||(!recording&&!importing&&file!=null)
        preview.isEnabled=hasText&&!recording
        share.isEnabled=hasText&&!recording
        export.isEnabled=hasText&&!recording
        play.isEnabled=file!=null&&!recording&&!busy
        remove.isEnabled=file!=null&&!recording&&!busy&&!importing
        importAudio.isEnabled=!recording&&!busy&&!importing
        language.isEnabled=!busy
        for(i in 0 until language.childCount) language.getChildAt(i).isEnabled=!busy
        val speakerModule=modules.firstOrNull { it.id=="speaker" }
        speakers.isEnabled=!busy&&speakerModule?.let { Store.installed(this,it) }==true
        if(!speakers.isEnabled&&!busy) speakers.isChecked=false
        progress.progress=TranscribeService.progress
        status.text=when {
            importing -> importStatus
            recording -> "Запись • ${Transcript.clock(RecordService.seconds.toDouble())}"
            RecordService.error.isNotEmpty() -> "Ошибка записи: ${RecordService.error}"
            busy -> TranscribeService.status
            module!=null&&!Store.installed(this,module) -> "Сначала установите модуль: ${module.title}"
            TranscribeService.status.isNotEmpty() -> TranscribeService.status
            else -> "Выберите запись и язык"
        }
        moduleRows.forEach { (m,line,b) ->
            val installed=Store.installed(this,m)
            line.text="${m.title}  •  " + if(installed) "Установлен ✓" else "${m.bytes/1_000_000} МБ\n${m.description}"
            b.text=if(installed) "Управление модулем" else "Скачать / установить"
            b.isEnabled=!busy&&!recording&&!importing
        }
    }
    private fun toggleRecord() {
        if(RecordService.recording){ startService(Intent(this,RecordService::class.java).setAction(RecordService.STOP));return }
        stopPlay()
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO,Manifest.permission.POST_NOTIFICATIONS),1);return
        }
        startForegroundService(Intent(this,RecordService::class.java))
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grants:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grants)
        if(requestCode==1&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED&&!RecordService.recording) toggleRecord()
    }
    private fun toggleTranscribe(){
        val intent=Intent(this,TranscribeService::class.java)
        if(TranscribeService.running){ startService(intent.setAction(TranscribeService.STOP));return }
        val f=selected()?:return
        if(!Store.installed(this,lang())){ toast("Установите языковой модуль ниже");return }
        stopPlay(); RecordService.error=""
        startForegroundService(intent.putExtra(TranscribeService.FILE,f.absolutePath).putExtra(TranscribeService.LANGUAGE,lang()).putExtra(TranscribeService.SPEAKERS,speakers.isChecked))
    }
    private fun moduleDialog(index:Int,m:Module){
        val choices=mutableListOf("Скачать файл модели в браузере","Установить скачанный файл")
        if(Store.installed(this,m)) choices.add("Удалить модуль")
        AlertDialog.Builder(this).setTitle(m.title+" • "+m.description)
            .setItems(choices.toTypedArray()){ _,i -> when(i){
                0 -> runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(m.url))) }.onFailure{toast("Не удалось открыть браузер")}
                1 -> pick(10+index)
                2 -> AlertDialog.Builder(this).setMessage("Удалить только этот модуль? Записи и тексты сохранятся.")
                    .setPositiveButton("Удалить"){_,_->Store.model(this,m.id).delete();refresh()}.setNegativeButton("Отмена",null).show()
            }}.setNegativeButton("Закрыть",null).show()
    }
    private fun withText(action:(File)->Unit){
        val f=selected()?.let { Store.textFor(it) }
        if(f?.isFile==true) action(f) else toast("Расшифровки ещё нет")
    }
    private fun showText(file:File){
        val original=file.readText()
        val content=TextView(this).apply { text=original; textSize=16f; setTextColor(ink); setTextIsSelectable(true); setPadding(dp(20),dp(12),dp(20),dp(12)) }
        val sc=ScrollView(this).apply{addView(content)}
        val d=AlertDialog.Builder(this).setTitle("Расшифровка").setView(sc).setPositiveButton("Закрыть",null)
        if(original.contains("(uz):")) d.setNeutralButton("Кириллица",null)
        val dialog=d.create();dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener{
            val b=dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            if(b.text=="Кириллица"){
                content.text=original.lineSequence().joinToString("\n"){ line ->
                    if("(uz):" in line) line.substringBefore("(uz):")+"(uz):"+UzbekScript.toCyrillic(line.substringAfter("(uz):")) else line
                }; b.text="Латиница"
            }else{content.text=original;b.text="Кириллица"}
        }
    }
    private fun shareText(file:File){
        AlertDialog.Builder(this).setTitle("Передать текст в ChatGPT?")
            .setMessage("Будет отправлена только расшифровка TXT. Аудио останется на телефоне. Текст покинет устройство после подтверждения в ChatGPT.")
            .setNegativeButton("Отмена",null).setPositiveButton("Передать"){_,_->
                val uri=FileProvider.getUriForFile(this,"$packageName.files",file)
                val send=Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.openai.chatgpt")
                    .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData=ClipData.newRawUri("Расшифровка",uri)
                runCatching { startActivity(send) }.onFailure { toast("ChatGPT не принимает файл. Сохраните TXT и прикрепите его в чате.") }
            }.show()
    }
    private fun saveAs(file:File){
        pendingSave=file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,file.name),20)
    }
    private fun deleteRecording(){
        val f=selected()?:return
        AlertDialog.Builder(this).setMessage("Удалить запись и текст без восстановления?")
            .setPositiveButton("Удалить"){_,_->stopPlay();Store.textFor(f).delete();Store.checkpoint(f).delete();f.delete();refresh()}
            .setNegativeButton("Отмена",null).show()
    }
    private fun pick(code:Int){
        if(importing||RecordService.recording||TranscribeService.running)return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),code)
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        val uri=data?.data?:return
        if(resultCode!=RESULT_OK)return
        when(requestCode){
            in 10..12 -> {
                val m=modules[requestCode-10]; importing=true;importStatus="Установка: ${m.title}"
                thread {
                    val r=runCatching { Store.install(this,m,uri){ pct->importStatus="Проверка и установка: ${m.title} $pct%" } }
                    importing=false;runOnUiThread{toast(if(r.isSuccess)"Модуль установлен" else "Ошибка: ${r.exceptionOrNull()?.message}");refresh()}
                }
            }
            20 -> pendingSave?.let { src ->
                runCatching { contentResolver.openOutputStream(uri,"wt")!!.use{out->src.inputStream().use{it.copyTo(out)}} }
                    .onSuccess{toast("Текст сохранён")}.onFailure{toast("Ошибка сохранения: ${it.message}")}
            }
            30 -> {
                importing=true;importStatus="Импорт аудио…"
                thread {
                    val dst=File(Store.records(this),"Импорт_${System.currentTimeMillis()}.wav")
                    val tmp=File(dst.path+".part")
                    val result=runCatching {
                        var written=0L
                        contentResolver.openInputStream(uri)!!.use{input->tmp.outputStream().use{out->
                            val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;written+=n;check(written<=44L+MAX_SECONDS*RATE*2L){"Запись длиннее 60 минут"};out.write(b,0,n)}
                        }}
                        val head=ByteArray(44)
                        tmp.inputStream().use{check(it.read(head)==44){"Пустой файл"}}
                        val expected=Wav.header((tmp.length()-44).toInt())
                        check(head.contentEquals(expected)){"Поддерживается стандартный WAV: PCM16, 16 кГц, моно"}
                        check(tmp.length()>44&&tmp.length()%2L==0L){"Пустой или повреждённый WAV"}
                        check(tmp.renameTo(dst))
                    }
                    tmp.delete();importing=false;runOnUiThread{toast(if(result.isSuccess)"Запись добавлена" else "Ошибка: ${result.exceptionOrNull()?.message}");refresh()}
                }
            }
        }
    }
    private fun stopPlay(){ player?.release();player=null;if(::play.isInitialized)play.text="Прослушать" }
    private fun togglePlay(){
        if(player!=null){stopPlay();return}
        val f=selected()?:return
        runCatching {
            player=MediaPlayer().apply{setDataSource(f.absolutePath);setOnCompletionListener{stopPlay()};prepare();start()}
            play.text="Остановить"
        }.onFailure{stopPlay();toast("Ошибка воспроизведения")}
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
}
