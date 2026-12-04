package uz.localnote;

import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Locale;

final class ModelStore {
    enum Model {
        MULTI("Русский / авто","multi.bin",
             "https://huggingface.co/ggerganov/whisper.cpp/resolve/0b364b566045a405be7225ee1e415a073e04da77/ggml-small-q5_1.bin",
             "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
        UZBEK("Узбекский","uzbek.bin",
             "https://huggingface.co/murodulloh/notable-speech-models/resolve/main/ggml-uz-small-q5_1.bin",
             "1dfbe32b857f7b0856af708de4689a204ffd9225980e12811c79d8c6d1a9a996");
        final String label,name,url,sha;
        Model(String label,String name,String url,String sha){this.label=label;this.name=name;this.url=url;this.sha=sha;}
    }
    static File file(Context ctx,Model m){return new File(new File(ctx.getFilesDir(),"models"),m.name);}
    static boolean installed(Context ctx,Model m){return file(ctx,m).isFile();}
    static Model forLanguage(String language){return "uz".equals(language)?Model.UZBEK:Model.MULTI;}
    static void install(Context ctx,Uri uri,Model model) throws Exception {
        File target=file(ctx,model), dir=target.getParentFile();
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Не удалось создать папку моделей");
        File temp=File.createTempFile("import-",".part",dir);
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=ctx.getContentResolver().openInputStream(uri);
                OutputStream out=new BufferedOutputStream(new FileOutputStream(temp))) {
                if(in==null)throw new IOException("Файл недоступен");
                byte[] b=new byte[128*1024];long size=0;
                for(int n;(n=in.read(b))!=-1;){
                    size+=n;
                    if(size>220_000_000L)throw new IOException("Выбран не тот файл модели");
                    digest.update(b,0,n);out.write(b,0,n);
                }
            }
            StringBuilder hash=new StringBuilder();
            for(byte b:digest.digest())hash.append(String.format(Locale.ROOT,"%02x",b&255));
            if(!model.sha.equals(hash.toString()))throw new IOException("Контрольная сумма не совпала. Скачайте нужную модель заново.");
            Files.move(temp.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally {temp.delete();}
    }
}
