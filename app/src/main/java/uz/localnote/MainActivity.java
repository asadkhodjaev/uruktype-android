package uz.localnote;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int PICK_AUDIO=101,PICK_MULTI=102,PICK_UZ=103,SAVE_TEXT=104,MIC=105,NOTIFICATIONS=106;
    private static final int NAVY=0xff14283e,PANEL=0xff203b53,GREEN=0xff73c8b3,WHITE=0xfff4f8fa,MUTED=0xffb0c5d6;
    private LinearLayout root,models;
    private TextView timer,status,audioLabel,modelLabel,help;
    private Button record,select,recognize,stop,send,save,convert,copy,settings;
    private Button downloadMulti,importMulti,downloadUz,importUz;
    private RadioGroup language;
    private RadioButton ru,uz,auto;
    private EditText transcript;
    private ProgressBar bar;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private volatile boolean importing=false;
    private String importStatus="",exportText="",languageCode="ru";
    private long shownRevision=-1;
    private boolean wasBusy=false;
    private String pendingServiceAction;
    private final Runnable refreshLoop=new Runnable(){@Override public void run(){refresh();handler.postDelayed(this,400);}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        build();
        languageCode=LocalFiles.prefs(this).getString("language","ru");
        language.check(languageCode.equals("uz")?uz.getId():languageCode.equals("auto")?auto.getId():ru.getId());
        transcript.setText(WorkService.busy()?WorkService.liveText:LocalFiles.readTranscript(this));
        shownRevision=WorkService.revision;
        if(state==null)handleIncoming(getIntent());
        refresh();
        handler.post(refreshLoop);
    }
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);handleIncoming(i);}
    private void handleIncoming(Intent i){
        if(Intent.ACTION_SEND.equals(i.getAction())&&i.getType()!=null&&i.getType().startsWith("audio/")){
            Uri source;
            if(Build.VERSION.SDK_INT>=33)source=i.getParcelableExtra(Intent.EXTRA_STREAM,Uri.class);
            else source=i.getParcelableExtra(Intent.EXTRA_STREAM);
            if(source!=null&& !WorkService.busy()&&!importing) {
                new AlertDialog.Builder(this).setTitle("Импорт аудио")
                    .setMessage("Скопировать полученную запись в закрытое хранилище LocalNote?")
                    .setNegativeButton("Отмена",null).setPositiveButton("Импортировать",(d,w)->importAudio(source)).show();
            }
        }
    }
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}
    private GradientDrawable bg(int color,int rad){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(rad));return d;}
    private TextView label(String value,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setPadding(0,dp(4),0,dp(4));return t;
    }
    private LinearLayout vpanel(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);v.setPadding(dp(16),dp(12),dp(16),dp(12));v.setBackground(bg(PANEL,16));return v;}
    private void add(LinearLayout parent,View child){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(8);parent.addView(child,p);}
    private Button button(String title, boolean accent,Runnable action){
        Button b=new Button(this);b.setAllCaps(false);b.setText(title);b.setTextSize(15);b.setTextColor(accent?NAVY:WHITE);b.setBackground(bg(accent?GREEN:0xff365a72,11));
        b.setPadding(dp(10),dp(11),dp(10),dp(11));b.setMinHeight(dp(48));b.setOnClickListener(v->action.run());return b;
    }
    private LinearLayout row(View left,View right){
        LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.rightMargin=dp(6);r.addView(left,p);
        LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(0,-2,1);q.leftMargin=dp(6);r.addView(right,q);return r;
    }
    private void build(){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(NAVY);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(18),dp(20),dp(18),dp(30));
        scroll.addView(root);
        add(root,label("LocalNote 0.1.1",32,WHITE,true));add(root,label("Локальная расшифровка  •  RU / UZ",14,GREEN,false));
        LinearLayout recording=vpanel();
        timer=label("00:00:00",32,WHITE,true);timer.setGravity(Gravity.CENTER);add(recording,timer);
        record=button("●  Начать запись",true,this::recordAction);
        select=button("Выбрать аудио",false,()->pick(PICK_AUDIO,"audio/*"));
        add(recording,row(record,select));
        audioLabel=label("Аудиофайл не выбран",14,MUTED,false);add(recording,audioLabel);
        add(recording,label("До 60 минут • диктофон и аудиофайл",12,MUTED,false));add(root,recording);

        LinearLayout processing=vpanel();add(processing,label("Язык распознавания",18,WHITE,true));
        language=new RadioGroup(this);language.setOrientation(RadioGroup.HORIZONTAL);
        ru=radio("Русский");uz=radio("Ўзбекча");auto=radio("Авто");
        language.setOnCheckedChangeListener((g,id)->{
            languageCode=id==uz.getId()?"uz":id==auto.getId()?"auto":"ru";
            LocalFiles.prefs(this).edit().putString("language",languageCode).apply();
            refresh();
        });add(processing,language);
        modelLabel=label("",14,MUTED,false);add(processing,modelLabel);
        settings=button("Установить модели",false,()->models.setVisibility(models.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));add(processing,settings);
        models=vpanel();
        add(models,label("Загрузите .bin один раз • проверка SHA-256",13,MUTED,false));
        downloadMulti=button("Скачать RU / авто",false,()->download(ModelStore.Model.MULTI));
        importMulti=button("Импорт RU / авто",false,()->pick(PICK_MULTI,"*/*"));
        downloadUz=button("Скачать UZ",false,()->download(ModelStore.Model.UZBEK));
        importUz=button("Импорт UZ",false,()->pick(PICK_UZ,"*/*"));
        add(models,row(downloadMulti,importMulti));add(models,row(downloadUz,importUz));
        models.setVisibility(View.GONE);add(processing,models);
        recognize=button("Распознать запись",true,this::transcribeAction);stop=button("Отменить обработку",false,()->service(WorkService.CANCEL,false));
        add(processing,recognize);add(processing,stop);stop.setVisibility(View.GONE);
        bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(100);add(processing,bar);
        status=label("Готово",13,MUTED,false);status.setMinHeight(dp(40));add(processing,status);add(root,processing);

        LinearLayout output=vpanel();add(output,label("Расшифровка",18,WHITE,true));
        transcript=new EditText(this);transcript.setTextSize(16);transcript.setTextColor(NAVY);transcript.setHintTextColor(0xff607080);
        transcript.setBackground(bg(WHITE,10));transcript.setHint("Здесь появится распознанный текст");
        transcript.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        transcript.setGravity(Gravity.TOP|Gravity.START);transcript.setPadding(dp(12),dp(12),dp(12),dp(12));
        transcript.setMinLines(7);transcript.setMaxLines(15);transcript.setVerticalScrollBarEnabled(true);
        transcript.setOnTouchListener((v,event)->{if(v.canScrollVertically(1)||v.canScrollVertically(-1)){v.getParent().requestDisallowInterceptTouchEvent(event.getAction()!=MotionEvent.ACTION_UP&&event.getAction()!=MotionEvent.ACTION_CANCEL);}return false;});
        add(output,transcript);
        convert=button("Ўзбекча: в кириллицу",false,this::convertText);
        copy=button("Копировать",false,()->copyText(transcript.getText().toString()));
        add(output,row(convert,copy));
        save=button("Сохранить TXT",false,this::saveText);add(output,save);
        send=button("Передать текст в ChatGPT",true,this::sendText);add(output,send);
        help=label("Аудио обрабатывается на телефоне. При отправке текст может покинуть устройство. Служебные записи передавайте только при наличии разрешения.",12,MUTED,false);add(output,help);
        add(root,output);
        setContentView(scroll);
    }
    private RadioButton radio(String title){
        RadioButton r=new RadioButton(this);r.setId(View.generateViewId());r.setText(title);r.setTextColor(WHITE);
        r.setTextSize(13);language.addView(r,new RadioGroup.LayoutParams(0,-2,1));return r;
    }
    private void refresh(){
        if(timer==null||models==null)return;
        boolean rec="recording".equals(WorkService.phase),processing="processing".equals(WorkService.phase);
        boolean busy=rec||processing||importing;
        long sec=rec||processing?Math.max(0,(SystemClock.elapsedRealtime()-WorkService.startedAt)/1000):0;
        timer.setText(String.format(Locale.ROOT,"%02d:%02d:%02d",sec/3600,sec/60%60,sec%60));
        audioLabel.setText(LocalFiles.audioName(this));
        modelLabel.setText((ModelStore.installed(this,ModelStore.Model.MULTI)?"✓":"○")+" RU / авто     "+(ModelStore.installed(this,ModelStore.Model.UZBEK)?"✓":"○")+" UZ");
        record.setText(rec?"■  Остановить":"●  Начать запись");record.setEnabled(!processing&&!importing);
        select.setEnabled(!busy);
        recognize.setEnabled(!busy&&LocalFiles.audio(this)!=null&&ModelStore.installed(this,ModelStore.forLanguage(languageCode)));
        stop.setVisibility(processing?View.VISIBLE:View.GONE);
        for(View v:new View[]{ru,uz,auto,settings,downloadMulti,importMulti,downloadUz,importUz})v.setEnabled(!busy);
        status.setText(importing?importStatus:WorkService.status);
        bar.setProgress(WorkService.progress);
        if(shownRevision!=WorkService.revision){
            transcript.setText(WorkService.liveText);
            shownRevision=WorkService.revision;
        }
        if(wasBusy&&!busy){transcript.setEnabled(true);}
        transcript.setEnabled(!processing);
        boolean canShare=!busy&&transcript.length()>0;
        // Refresh on edit as well, without replacing user's modifications.
        send.setEnabled(canShare);save.setEnabled(canShare);copy.setEnabled(canShare);convert.setEnabled(canShare);
        wasBusy=busy;
    }
    private void pick(int request,String mime){
        if(importing||WorkService.busy())return;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        try{startActivityForResult(i,request);}catch(ActivityNotFoundException e){message("Нет приложения выбора файлов");}
    }
    private void download(ModelStore.Model model){
        new AlertDialog.Builder(this).setTitle("Загрузка модели").setMessage("Браузер скачает проверяемый файл ~190 МБ. Затем вернитесь и нажмите «Импорт». Сам LocalNote не имеет доступа к интернету.")
            .setNegativeButton("Отмена",null)
            .setPositiveButton("Скачать",(d,w)->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(model.url)));}catch(Exception e){message("Нет браузера");}}).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        switch(request){
            case PICK_AUDIO:importAudio(uri);break;
            case PICK_MULTI:importModel(uri,ModelStore.Model.MULTI);break;
            case PICK_UZ:importModel(uri,ModelStore.Model.UZBEK);break;
            case SAVE_TEXT:
                try(OutputStream out=getContentResolver().openOutputStream(uri,"w")){
                    if(out==null)throw new IOException("Файл недоступен");
                    out.write(exportText.getBytes(StandardCharsets.UTF_8));message("Текст сохранён");
                }catch(IOException e){message(e.getMessage());}finally{exportText="";}
                break;
        }
    }
    private void importAudio(Uri uri){
        if(importing||WorkService.busy())return;
        importing=true;importStatus="Копирование аудиофайла в локальное хранилище…";refresh();
        new Thread(()->{
            try{LocalFiles.importAudio(getApplicationContext(),uri);finishImport("Аудиофайл выбран");}
            catch(Exception e){finishImport("Ошибка импорта: "+e.getMessage());}
        },"audio-import").start();
    }
    private void importModel(Uri uri,ModelStore.Model m){
        if(importing||WorkService.busy())return;
        importing=true;importStatus="Установка и проверка модели…";refresh();
        new Thread(()->{
            try{ModelStore.install(getApplicationContext(),uri,m);finishImport("Модель установлена: "+m.label);}
            catch(Exception e){finishImport("Ошибка модели: "+e.getMessage());}
        },"model-import").start();
    }
    private void finishImport(String m){
        WorkService.status=m;importing=false;runOnUiThread(()->{if(!isFinishing())refresh();});
    }
    private void service(String action,boolean foreground){
        if(foreground&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED
            &&!LocalFiles.prefs(this).getBoolean("askedNotifications",false)){
            LocalFiles.prefs(this).edit().putBoolean("askedNotifications",true).apply();
            pendingServiceAction=action;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFICATIONS);return;
        }
        Intent i=new Intent(this,WorkService.class).setAction(action).putExtra("language",languageCode);
        try{if(foreground)startForegroundService(i);else startService(i);}
        catch(Exception e){message("Ошибка запуска: "+e.getMessage());}
    }
    private void recordAction(){
        if("recording".equals(WorkService.phase)){service(WorkService.STOP,false);return;}
        if(importing||WorkService.busy())return;
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC);return;
        }
        new AlertDialog.Builder(this).setTitle("Запись разговора")
            .setMessage("Запись сохраняется только на телефоне. Перед записью других лиц убедитесь, что у вас есть необходимые согласия.")
            .setNegativeButton("Отмена",null).setPositiveButton("Начать",(d,w)->service(WorkService.RECORD,true)).show();
    }
    @Override public void onRequestPermissionsResult(int request,String[] p,int[] grants){
        super.onRequestPermissionsResult(request,p,grants);
        if(request==NOTIFICATIONS){String action=pendingServiceAction;pendingServiceAction=null;if(action!=null&&!WorkService.busy())service(action,true);return;}
        if(request==MIC&&grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)recordAction();
        else if(request==MIC)message("Разрешите микрофон или импортируйте готовый аудиофайл");
    }
    private void transcribeAction(){
        if(importing||WorkService.busy())return;
        service(WorkService.TRANSCRIBE,true);
        refresh();
    }
    private void convertText(){
        String original=transcript.getText().toString();
        String converted=UzbekCyrillic.convert(original);
        new AlertDialog.Builder(this).setTitle("Узбекская кириллица").setMessage("Преобразование приблизительное: проверьте имена, фамилии и аббревиатуры. Исходная расшифровка остаётся сохранённой.")
            .setNegativeButton("Отмена",null).setPositiveButton("Преобразовать",(d,w)->transcript.setText(converted)).show();
    }
    private void copyText(String text){
        ClipboardManager manager=getSystemService(ClipboardManager.class);
        ClipData clip=ClipData.newPlainText("LocalNote",text);
        if(Build.VERSION.SDK_INT>=33){PersistableBundle b=new PersistableBundle();b.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true);clip.getDescription().setExtras(b);}
        manager.setPrimaryClip(clip);message("Текст скопирован");
    }
    private void saveText(){
        exportText=transcript.getText().toString();
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE,"LocalNote-"+System.currentTimeMillis()+".txt");
        try{startActivityForResult(i,SAVE_TEXT);}catch(Exception e){message("Нет приложения сохранения файлов");}
    }
    private void sendText(){
        if(transcript.length()==0)return;
        String text=transcript.getText().toString();
        new AlertDialog.Builder(this).setTitle("Передать только текст?")
            .setMessage("Аудио останется на телефоне. При отправке расшифровки в ChatGPT она будет обрабатываться облачным сервисом. Убедитесь, что текст разрешено передавать.")
            .setNegativeButton("Отмена",null)
            .setNeutralButton("Копировать и открыть",(d,w)->{
                if(text.length()>150000){message("Длинный текст лучше сохранить в TXT и прикрепить в ChatGPT");return;}
                copyText(text);
                try{
                    Intent app=getPackageManager().getLaunchIntentForPackage("com.openai.chatgpt");
                    if(app!=null)startActivity(app);else startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/")));
                }catch(Exception e){message("Текст скопирован. Откройте ChatGPT вручную.");}
            })
            .setPositiveButton("Поделиться",(d,w)->{
                if(text.length()>150000){saveText();message("Прикрепите сохранённый TXT в ChatGPT");return;}
                Intent i=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text);
                try{startActivity(Intent.createChooser(i,"Передать расшифровку"));}catch(Exception e){message("Используйте копирование текста");}
            }).show();
    }
    private void message(String value){Toast.makeText(this,value==null?"Ошибка":value,Toast.LENGTH_LONG).show();}
    @Override protected void onDestroy(){handler.removeCallbacks(refreshLoop);super.onDestroy();}
}
