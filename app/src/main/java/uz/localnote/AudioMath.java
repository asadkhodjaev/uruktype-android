package uz.localnote;

import java.io.IOException;

final class AudioMath {
    static final int RATE=16000;
    static final long MAX_SAMPLES=60L*60*RATE;
    static final int MAX_CHUNK=25*RATE;
    interface SampleSink { void accept(short sample) throws IOException; }

    /** Stateful linear resampling; lightly averages groups on downsampling to reduce aliasing. */
    static final class Resampler {
        private final int rate;
        private final SampleSink out;
        private long index=-1, next=0;
        private float last;
        private double sum=0;
        private int count=0;
        Resampler(int rate, SampleSink out) {
            if(rate<4000 || rate>384000) throw new IllegalArgumentException("Sample rate");
            this.rate=rate; this.out=out;
        }
        void push(float value) throws IOException {
            value=Math.max(-1f,Math.min(0.9999695f,Float.isFinite(value)?value:0f));
            ++index;
            if(rate>=RATE) {
                sum+=value; count++;
                // Rational phase, no cumulative floating point drift.
                if((index+1)*RATE >= (next+1)*rate) {
                    write((float)(sum/count)); next++; sum=0; count=0;
                }
            } else {
                while(next*(long)rate<=index*(long)RATE) {
                    double at=next*(double)rate/RATE;
                    float f=index==0?value:(float)(last+(value-last)*(at-(index-1)));
                    write(f); next++;
                }
            }
            last=value;
        }
        void finish() throws IOException {
            if(rate>=RATE && count>0 && (index+1)*RATE-next*(long)rate>=rate/2) {
                write((float)(sum/count)); sum=0;count=0;
            } else if(rate<RATE) {
                long wanted=Math.round((index+1)*(double)RATE/rate);
                while(next<wanted){write(last);next++;}
            }
        }
        private void write(float v) throws IOException {
            out.accept((short)Math.round(Math.max(-1f,Math.min(0.9999695f,v))*32768f));
        }
    }

    /** Seek the quietest half-second window from 18–25 s; final chunk stays intact. */
    static int chunkEnd(float[] pcm, boolean last) {
        if(last || pcm.length<=18*RATE) return pcm.length;
        int width=RATE/2, min=18*RATE, max=Math.min(pcm.length-width,MAX_CHUNK-width);
        double best=Double.POSITIVE_INFINITY;
        int cut=pcm.length;
        for(int j=min;j<=max;j+=RATE/10) {
            double energy=0;
            for(int i=j;i<j+width;i+=4) energy+=pcm[i]*pcm[i];
            if(energy<=best){best=energy;cut=j+width/2;}
        }
        return cut;
    }
    static boolean almostSilent(float[] pcm) {
        double e=0;
        for(float v:pcm)e+=v*v;
        return pcm.length==0 || e/pcm.length<1e-9;
    }
}
