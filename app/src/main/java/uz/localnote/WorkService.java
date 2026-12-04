package uz.localnote;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.media.MediaRecorder;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WorkService extends Service {
    static final String RECORD="record",STOP="stop",TRANSCRIBE="transcribe",CANCEL="cancel";
    static final int ID=2713;
    static volatile String phase="idle", status="Готово к работе", liveText="";
    static volatile int progress=0;
    static volatile long startedAt=0, revision=0;
    static volatile boolean partial=false;
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private volatile NativeWhisper engine;
    private final Handler monitor=new Handler(Looper.getMainLooper());
    private volatile String chunkDescription="";
    private volatile long chunkStarted=0;
    private final Runnable heartbeat=new Runnable(){
        @Override public void run(){
            if(!"processing".equals(phase))return;
            long begin=chunkStarted;
            if(begin>0&&!cancelled.get()){
                NativeWhisper e=engine;
                int d=e==null?0:e.diagnostics();
                int stage=d>>>24,tokens=d&0x00ffffff;
                String step=stage==1?"спектр / язык":stage==2?"анализ речи":stage==3?"текст ("+tokens+" токенов)":e==null?"загрузка модели":"подготовка фрагмента";
                status=chunkDescription+" • "+step+" • "+Math.max(0,(SystemClock.elapsedRealtime()-begin)/1000)+" с";
                notifyProgress();
            }
            monitor.postDelayed(this,1000);
        }
    };
    private MediaRecorder recorder;
    private File recording;
    private PowerManager.WakeLock wakeLock;
    private volatile Thread worker;
    static boolean busy(){return !"idle".equals(phase);}

    @Override public void onCreate(){
        super.onCreate();
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("localnote-work","LocalNote — обработка",NotificationManager.IMPORTANCE_LOW));
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null)return START_NOT_STICKY;
        String action=intent.getAction();
        if(STOP.equals(action)&&"recording".equals(phase)) finishRecording();
        else if(CANCEL.equals(action)&&"processing".equals(phase)){
            cancelled.set(true);NativeWhisper e=engine;if(e!=null)e.cancel();status="Остановка…";notifyProgress();
        }
        else if(RECORD.equals(action)&&!busy()) beginRecording();
        else if(TRANSCRIBE.equals(action)&&!busy()) beginTranscription(intent.getStringExtra("language"));
        else if(!busy())stopSelf();
        return START_NOT_STICKY;
    }

    private Notification notification(String text) {
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        boolean recordingNow="recording".equals(phase);
        PendingIntent end=PendingIntent.getService(this,2,new Intent(this,WorkService.class).setAction(recordingNow?STOP:CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder=new Notification.Builder(this,"localnote-work")
            .setSmallIcon(uz.localnote.R.drawable.ic_localnote).setContentTitle("LocalNote")
            .setContentText(text).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null,recordingNow?"Остановить":"Отменить",end).build());
        if(recordingNow)builder.setUsesChronometer(true).setWhen(System.currentTimeMillis()-(SystemClock.elapsedRealtime()-startedAt));
        else builder.setProgress(100,progress,progress==0);
        return builder.build();
    }
    private void foreground(boolean microphone) {
        Notification n=notification(status);
        if(Build.VERSION.SDK_INT>=30)startForeground(ID,n,microphone?ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE:ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else if(Build.VERSION.SDK_INT==29&&!microphone)startForeground(ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(ID,n);
    }
    private long lastNotify=0;
    private void notifyProgress(){
        long now=SystemClock.elapsedRealtime();
        if(now-lastNotify<800)return;
        lastNotify=now;
        try{getSystemService(NotificationManager.class).notify(ID,notification(status));}catch(Exception ignored){}
    }
    private void lock(){
        wakeLock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"LocalNote:audio");
        // Android dataSync foreground service may have a system time limit.
        wakeLock.acquire(6*60*60*1000L);
    }
    private void unlock(){if(wakeLock!=null&&wakeLock.isHeld())wakeLock.release();wakeLock=null;}

    private void beginRecording(){
        phase="recording";startedAt=SystemClock.elapsedRealtime();status="Идёт запись";
        try {
            foreground(true);lock();
            recording=new File(LocalFiles.dir(this,"audio"),"rec-"+System.currentTimeMillis()+".m4a");
            recorder=Build.VERSION.SDK_INT>=31?new MediaRecorder(this):new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioChannels(1);recorder.setAudioSamplingRate(16000);recorder.setAudioEncodingBitRate(64000);
            recorder.setOutputFile(recording.getAbsolutePath());recorder.setMaxDuration(3600000);
            recorder.setOnInfoListener((r,what,extra)->{
                if(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED)finishRecording();
            });
            recorder.setOnErrorListener((r,w,e)->finishRecording());
            recorder.prepare();recorder.start();
        }catch(Exception e){
            if(recorder!=null)try{recorder.release();}catch(Exception ignored){}
            recorder=null;if(recording!=null)recording.delete();
            done("Не удалось начать запись: "+error(e));
        }
    }
    private void finishRecording(){
        if(!"recording".equals(phase))return;
        boolean ok=false;
        if(recorder!=null){
            try{recorder.stop();ok=true;}catch(RuntimeException ignored){}
            finally{recorder.release();recorder=null;}
        }
        if(!ok&&recording!=null&&recording.length()>0) {
            android.media.MediaMetadataRetriever metadata=new android.media.MediaMetadataRetriever();
            try{metadata.setDataSource(recording.getAbsolutePath());
                ok=Long.parseLong(metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION))>0;
            }catch(Exception ignored){}finally{try{metadata.release();}catch(Exception ignored){}}
        }
        if(ok&&recording!=null&&recording.length()>0){
            LocalFiles.select(this,recording,"Запись "+new SimpleDateFormat("dd.MM.yyyy HH:mm",Locale.ROOT).format(new Date()));
            done("Запись сохранена. Выберите язык и нажмите «Распознать».");
        }else{
            if(recording!=null)recording.delete();
            done("Запись не сохранена: возможно, слишком короткая или микрофон недоступен.");
        }
    }
    private void beginTranscription(String language){
        File audio=LocalFiles.audio(this);
        if(language==null||!(language.equals("ru")||language.equals("uz")||language.equals("auto")))language="ru";
        final String lang=language;
        File model=ModelStore.file(this,ModelStore.forLanguage(lang));
        if(audio==null||!model.isFile()){
            done("Выберите аудио и установите модель для выбранного языка");return;
        }
        cancelled.set(false);phase="processing";startedAt=SystemClock.elapsedRealtime();
        progress=0;partial=false;status="Подготовка аудио";liveText="";revision++;
        try{foreground(false);lock();}
        catch(Exception e){done("Не удалось начать обработку: "+error(e));return;}
        worker=new Thread(()->runTranscription(audio,model,lang),"LocalNote-Transcription");
        worker.start();
        monitor.removeCallbacks(heartbeat);monitor.post(heartbeat);
    }
    private void runTranscription(File audio,File model,String lang){
        File pcm=null;
        String resultMessage;
        try {
            pcm=File.createTempFile("asr-",".pcm",getCacheDir());
            long total=AudioDecoder.decode(this,audio,pcm,cancelled,p->{
                progress=p/10;status="Подготовка аудио — "+p+"%";notifyProgress();
            });
            if(cancelled.get())throw new InterruptedIOException("Отменено");
            status="Загрузка локальной модели";progress=10;notifyProgress();
            chunkDescription="Загрузка локальной модели";chunkStarted=SystemClock.elapsedRealtime();
            File transcript=LocalFiles.newTranscript(this);
            StringBuilder text=new StringBuilder();
            NativeWhisper local=new NativeWhisper(model.getAbsolutePath());
            engine=local;
            chunkStarted=0;
            try(RandomAccessFile file=new RandomAccessFile(pcm,"r"); NativeWhisper owned=local){
                int threads=Math.max(1,Math.min(6,Runtime.getRuntime().availableProcessors()));
                long start=0;int chunks=0;
                while(start<total&&!cancelled.get()){
                    float[] buffer=AudioDecoder.readChunk(file,start,total);
                    int cut=AudioMath.chunkEnd(buffer,start+buffer.length==total);
                    float[] piece=cut==buffer.length?buffer:Arrays.copyOf(buffer,cut);
                    if(!AudioMath.almostSilent(piece)){
                        chunkDescription=String.format(Locale.ROOT,"Фрагмент %d • %02d:%02d / %02d:%02d",
                            chunks+1,start/AudioMath.RATE/60,start/AudioMath.RATE%60,total/AudioMath.RATE/60,total/AudioMath.RATE%60);
                        chunkStarted=SystemClock.elapsedRealtime();
                        status=chunkDescription+" • начало обработки";notifyProgress();
                        String recognized=owned.transcribe(piece,lang,threads);
                        chunkStarted=0;
                        if(!recognized.isEmpty()){
                            if(text.length()>0)text.append("\n\n");
                            text.append(recognized);
                        }
                    }
                    start+=cut;chunks++;
                    liveText=text.toString();revision++;
                    LocalFiles.saveTranscript(this,transcript,liveText);
                    partial=true;
                    progress=10+(int)(90L*start/total);
                    status=String.format(Locale.ROOT,"Распознавание — %d%% (%02d:%02d / %02d:%02d)",
                        progress,start/AudioMath.RATE/60,start/AudioMath.RATE%60,total/AudioMath.RATE/60,total/AudioMath.RATE%60);
                    notifyProgress();
                }
                if(cancelled.get())throw new InterruptedIOException("Отменено");
                engine=null;
                progress=100;partial=false;
                resultMessage=text.length()==0?"Речь не распознана. Проверьте запись или язык.":"Расшифровка готова. Можно редактировать и передавать текст.";
            } finally{chunkStarted=0;engine=null;}
        }catch(Exception|LinkageError|OutOfMemoryError e){
            resultMessage=(cancelled.get()?"Обработка остановлена.":"Не удалось распознать: "+error(e))+(partial?" Сохранена готовая часть.":"");
        }finally{
            if(pcm!=null)pcm.delete();
        }
        final String message=resultMessage;
        new Handler(Looper.getMainLooper()).post(()->done(message));
    }
    private static String error(Throwable e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    private void done(String message){
        monitor.removeCallbacks(heartbeat);chunkStarted=0;
        status=message;phase="idle";startedAt=0;worker=null;unlock();
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onTimeout(int startId,int foregroundServiceType){
        cancelled.set(true);NativeWhisper e=engine;if(e!=null)e.cancel();
        status="Системный лимит фоновой обработки. Готовая часть сохранена.";
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        monitor.removeCallbacks(heartbeat);
        if(recorder!=null){
            try{recorder.stop();}catch(Exception ignored){}try{recorder.release();}catch(Exception ignored){}recorder=null;
        }
        if(worker!=null){cancelled.set(true);NativeWhisper e=engine;if(e!=null)e.cancel();}
        unlock();
        super.onDestroy();
    }
}
