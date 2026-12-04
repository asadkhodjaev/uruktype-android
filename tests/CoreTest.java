package uz.localnote;
import java.util.ArrayList;
import java.util.List;
public class CoreTest {
    static void eq(Object a,Object b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
    static void check(boolean b,String reason){if(!b)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception{
        eq(UzbekCyrillic.convert("O‘zbekiston, Toshkent, g‘oya, yo‘l, yo‘q"),"Ўзбекистон, Тошкент, ғоя, йўл, йўқ");
        eq(UzbekCyrillic.convert("raqamli texnologiyalar"),"рақамли технологиялар");
        eq(UzbekCyrillic.convert("салом"),"салом");
        for(int rate:new int[]{8000,16000,22050,44100,48000,96000}){
            List<Short> output=new ArrayList<>();
            AudioMath.Resampler resample=new AudioMath.Resampler(rate,output::add);
            for(int i=0;i<rate;i++)resample.push(.25f);
            resample.finish();
            eq(output.size(),16000);
            for(short sample:output)eq(sample,(short)8192);
        }
        float[] chunk=new float[AudioMath.MAX_CHUNK];
        java.util.Arrays.fill(chunk,0.3f);
        java.util.Arrays.fill(chunk,20*16000,20*16000+8000,0);
        int cut=AudioMath.chunkEnd(chunk,false);
        check(cut>=20*16000&&cut<=20*16000+8000,"cut should fall in silence");
        eq(AudioMath.chunkEnd(chunk,true),chunk.length);
        eq(AudioMath.MAX_SAMPLES,57600000L);
        check(AudioMath.almostSilent(new float[16000]),"silence");
        check(!AudioMath.almostSilent(chunk),"speech");
        System.out.println("PASS: transliteration, resampling (6 sample rates), quiet-boundary splitting, one-hour limit, silence");
    }
}
