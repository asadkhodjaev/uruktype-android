package uz.localnote;
import java.nio.*;
import java.nio.file.*;
import java.util.concurrent.*;
/** Drives the same JNI bridge as Android on a runner with a real speech model. */
public final class NativeSmoke {
    public static void main(String[] args) throws Exception {
        byte[] input=Files.readAllBytes(Path.of(args[1]));
        if(input.length==0||input.length%2!=0||input.length>18*16000*2)throw new AssertionError("bad PCM fixture");
        ByteBuffer raw=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);
        float[] audio=new float[input.length/2];
        for(int i=0;i<audio.length;i++)audio[i]=raw.getShort()/32768f;
        long begin=System.nanoTime();
        try(NativeWhisper engine=new NativeWhisper(args[0])){
            ExecutorService pool=Executors.newSingleThreadExecutor();
            try {
                Future<String> result=pool.submit(()->engine.transcribe(audio,args[2],4));
                while(!result.isDone()){
                    int snapshot=engine.diagnostics();
                    System.out.println("stage="+(snapshot>>>24)+", tokens="+(snapshot&0xffffff));
                    Thread.sleep(1000);
                }
                String s=result.get(190,TimeUnit.SECONDS);
                System.out.println("Result: "+s);
                if(s.isBlank())throw new AssertionError("Empty transcript");
                if(args[2].equals("ru")&&!s.matches("(?s).*\\p{IsCyrillic}.*"))throw new AssertionError("Expected Cyrillic Russian transcript");
                if(args[2].equals("ru")&&!s.toLowerCase(java.util.Locale.ROOT).contains("тест")&&!s.toLowerCase(java.util.Locale.ROOT).contains("провер"))throw new AssertionError("Expected test phrase or check phrase");
            }finally{pool.shutdownNow();}
        }
        System.out.printf("PASS: JNI speech recognition (%s), %.2fs%n",args[2],(System.nanoTime()-begin)/1e9);
    }
}
