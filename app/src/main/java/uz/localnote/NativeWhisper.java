package uz.localnote;

import java.nio.charset.StandardCharsets;

final class NativeWhisper implements AutoCloseable {
    static { System.loadLibrary("localnote"); }
    private long handle;
    NativeWhisper(String path) {
        handle=open(path);
        if(handle==0) throw new IllegalStateException("Не удалось загрузить модель");
    }
    String transcribe(float[] data,String language,int threads) {
        long h;
        synchronized(this) { h=handle; }
        if(h==0) throw new IllegalStateException("Модель закрыта");
        // Only the owning worker calls decode and close. The UI may call cancel.
        return new String(decode(h,data,language,threads),StandardCharsets.UTF_8).trim();
    }
    synchronized int diagnostics() { return handle==0?0:snapshot(handle); }
    synchronized void cancel() { if(handle!=0) abort(handle); }
    @Override public synchronized void close() {
        if(handle!=0){ destroy(handle); handle=0; }
    }
    private static native long open(String path);
    private static native byte[] decode(long handle,float[] samples,String language,int threads);
    private static native int snapshot(long handle);
    private static native void abort(long handle);
    private static native void destroy(long handle);
}
