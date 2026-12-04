package uz.localnote;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.database.Cursor;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;

final class LocalFiles {
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("localnote",Context.MODE_PRIVATE);}
    static File dir(Context c,String name) throws IOException {
        File d=new File(c.getFilesDir(),name);
        if(!d.isDirectory()&&!d.mkdirs())throw new IOException("Не удалось создать папку");
        return d;
    }
    static File audio(Context c){
        String p=prefs(c).getString("audio","");
        File f=new File(p);
        if(p.isEmpty()||!f.isFile())return null;
        return f;
    }
    static String audioName(Context c){return prefs(c).getString("audioName","Аудиофайл не выбран");}
    static void select(Context c,File file,String label){
        prefs(c).edit().putString("audio",file.getAbsolutePath()).putString("audioName",label).apply();
    }
    static File importAudio(Context c,Uri uri) throws Exception {
        String name="Импортированное аудио";
        try(Cursor q=c.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(q!=null&&q.moveToFirst()&&q.getString(0)!=null)name=q.getString(0);
        }catch(Exception ignored){}
        File folder=dir(c,"audio"),part=File.createTempFile("import-",".part",folder);
        File target=new File(folder,UUID.randomUUID()+".audio");
        try {
            try(InputStream in=c.getContentResolver().openInputStream(uri);
                OutputStream out=new BufferedOutputStream(new FileOutputStream(part))){
                if(in==null)throw new IOException("Файл недоступен");
                byte[] b=new byte[128*1024];long total=0;
                for(int n;(n=in.read(b))!=-1;){
                    total+=n;if(total>1024L*1024*1024)throw new IOException("Размер превышает 1 ГБ");
                    out.write(b,0,n);
                }
                if(total==0)throw new IOException("Пустой файл");
            }
            Files.move(part.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE);
            select(c,target,name);
            return target;
        }finally{part.delete();}
    }
    static File newTranscript(Context c) throws IOException {
        return new File(dir(c,"transcripts"),UUID.randomUUID()+".txt");
    }
    static void saveTranscript(Context c,File file,String text) throws IOException {
        File tmp=File.createTempFile("save-",".part",file.getParentFile());
        try {
            Files.write(tmp.toPath(),text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            prefs(c).edit().putString("lastTranscript",file.getAbsolutePath()).apply();
        }finally{tmp.delete();}
    }
    static File lastTranscript(Context c) {
        String p=prefs(c).getString("lastTranscript","");
        return p.isEmpty()?null:new File(p);
    }
    static String readTranscript(Context c){
        File f=lastTranscript(c);
        if(f==null||!f.isFile())return "";
        try {return new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}
        catch(IOException ignored){return "";}
    }
}
