package uz.localnote;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.*;
import java.nio.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class AudioDecoder {
    interface Progress {void update(int percent);}
    static long decode(Context ctx,File source,File pcm,AtomicBoolean cancel,Progress progress) throws Exception {
        MediaExtractor extractor=new MediaExtractor();
        MediaCodec codec=null;
        boolean started=false;
        try (BufferedOutputStream out=new BufferedOutputStream(new FileOutputStream(pcm),128*1024)) {
            extractor.setDataSource(source.getAbsolutePath());
            MediaFormat format=null;
            int track=-1;
            for(int i=0;i<extractor.getTrackCount();i++) {
                MediaFormat f=extractor.getTrackFormat(i);
                String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime!=null&&mime.startsWith("audio/")){format=f;track=i;break;}
            }
            if(format==null)throw new IOException("В файле нет аудиодорожки");
            long duration=format.containsKey(MediaFormat.KEY_DURATION)?format.getLong(MediaFormat.KEY_DURATION):0;
            if(duration>3_601_000_000L)throw new IOException("Запись длиннее 60 минут");
            extractor.selectTrack(track);
            final long[] count={0};
            AudioMath.SampleSink sink=sample->{
                if(cancel.get())throw new InterruptedIOException("Отменено");
                if(++count[0]>AudioMath.MAX_SAMPLES+AudioMath.RATE)throw new IOException("Запись длиннее 60 минут");
                out.write(sample&255);out.write((sample>>>8)&255);
            };
            String mime=format.getString(MediaFormat.KEY_MIME);
            if("audio/raw".equals(mime)) {
                // WAV/raw PCM is already decoded. Read one packet at a time.
                PcmReader reader=new PcmReader(format,sink);
                ByteBuffer buffer=ByteBuffer.allocateDirect(1024*1024);
                while(!cancel.get()){
                    buffer.clear();
                    int n=extractor.readSampleData(buffer,0);
                    if(n<0)break;
                    if(n>buffer.capacity())throw new IOException("Слишком большой аудиоблок");
                    buffer.position(0);buffer.limit(n);reader.read(buffer);
                    if(duration>0)progress.update((int)Math.min(100,extractor.getSampleTime()*100/duration));
                    extractor.advance();
                }
                reader.finish();
            } else {
                codec=MediaCodec.createDecoderByType(mime);
                codec.configure(format,null,null,0);
                codec.start();
                started=true;
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                PcmReader reader=null;
                boolean inputEnd=false, outputEnd=false;
                long lastOutput=System.nanoTime();
                while(!outputEnd&&!cancel.get()) {
                    if(!inputEnd) {
                        int index=codec.dequeueInputBuffer(10_000);
                        if(index>=0) {
                            ByteBuffer input=codec.getInputBuffer(index);
                            if(input==null)throw new IOException("Декодер недоступен");
                            input.clear();
                            int n=extractor.readSampleData(input,0);
                            if(n<0){codec.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnd=true;}
                            else {
                                if(n>input.capacity())throw new IOException("Слишком большой аудиоблок");
                                codec.queueInputBuffer(index,0,n,Math.max(0,extractor.getSampleTime()),0);
                                extractor.advance();
                            }
                        }
                    }
                    int index=codec.dequeueOutputBuffer(info,10_000);
                    if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if(reader!=null)reader.finish();
                        reader=new PcmReader(codec.getOutputFormat(),sink);
                    } else if(index>=0) {
                        lastOutput=System.nanoTime();
                        try {
                            ByteBuffer buffer=codec.getOutputBuffer(index);
                            if(info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                                if(buffer==null)throw new IOException("Пустой буфер аудио");
                                if(reader==null)reader=new PcmReader(codec.getOutputFormat(),sink);
                                buffer.position(info.offset);buffer.limit(info.offset+info.size);
                                reader.read(buffer.slice());
                            }
                            if(duration>0)progress.update((int)Math.min(100,Math.max(0,info.presentationTimeUs)*100/duration));
                            outputEnd=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                        } finally {codec.releaseOutputBuffer(index,false);}
                    }
                    if(System.nanoTime()-lastOutput>60_000_000_000L)throw new IOException("Декодер не отвечает");
                }
                if(reader!=null)reader.finish();
            }
            if(cancel.get())throw new InterruptedIOException("Отменено");
            if(count[0]==0)throw new IOException("Пустая аудиозапись");
            return count[0];
        } finally {
            if(codec!=null) { if(started)try{codec.stop();}catch(RuntimeException ignored){} codec.release(); }
            extractor.release();
        }
    }
    private static final class PcmReader {
        final int channels, encoding, bytes;
        final AudioMath.Resampler resampler;
        PcmReader(MediaFormat format,AudioMath.SampleSink sink) throws IOException {
            channels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            encoding=format.containsKey(MediaFormat.KEY_PCM_ENCODING)?
                    format.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
            if(channels<1||channels>32)throw new IOException("Число аудиоканалов не поддерживается");
            switch(encoding) {
                case AudioFormat.ENCODING_PCM_8BIT: bytes=1;break;
                case AudioFormat.ENCODING_PCM_16BIT:bytes=2;break;
                case AudioFormat.ENCODING_PCM_24BIT_PACKED:bytes=3;break;
                case AudioFormat.ENCODING_PCM_32BIT:case AudioFormat.ENCODING_PCM_FLOAT:bytes=4;break;
                default:throw new IOException("Неподдерживаемый формат PCM");
            }
            resampler=new AudioMath.Resampler(format.getInteger(MediaFormat.KEY_SAMPLE_RATE),sink);
        }
        void read(ByteBuffer b) throws IOException {
            b.order(ByteOrder.LITTLE_ENDIAN);
            int frame=bytes*channels;
            if(b.remaining()%frame!=0)throw new IOException("Неполный аудиокадр");
            while(b.remaining()>=frame){
                float sum=0;
                for(int c=0;c<channels;c++) {
                    switch(encoding) {
                        case AudioFormat.ENCODING_PCM_8BIT:sum+=((b.get()&255)-128)/128f;break;
                        case AudioFormat.ENCODING_PCM_16BIT:sum+=b.getShort()/32768f;break;
                        case AudioFormat.ENCODING_PCM_24BIT_PACKED:
                            int v=(b.get()&255)|((b.get()&255)<<8)|(b.get()<<16);sum+=v/8388608f;break;
                        case AudioFormat.ENCODING_PCM_32BIT:sum+=b.getInt()/2147483648f;break;
                        case AudioFormat.ENCODING_PCM_FLOAT:sum+=b.getFloat();break;
                    }
                }
                resampler.push(sum/channels);
            }
        }
        void finish()throws IOException{resampler.finish();}
    }
    static float[] readChunk(RandomAccessFile file,long start,long total) throws IOException {
        int n=(int)Math.min(AudioMath.MAX_CHUNK,total-start);
        byte[] raw=new byte[n*2];
        file.seek(start*2);file.readFully(raw);
        float[] result=new float[n];
        ByteBuffer b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<n;i++)result[i]=b.getShort()/32768f;
        return result;
    }
}
