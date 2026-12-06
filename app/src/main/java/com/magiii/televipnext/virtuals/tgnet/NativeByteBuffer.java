package com.magiii.televipnext.virtuals.tgnet;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;

public class NativeByteBuffer {

    private static final int MAX_READ_BYTES = 4 * 1024 * 1024;
    private static volatile Field cachedBufferField;
    private static volatile boolean bufferFieldScanned;
    private static volatile Constructor<?> cachedSizeCtor;
    private static volatile boolean sizeCtorScanned;

    public final Object nativeByteBuffer;

    public NativeByteBuffer(Object obj){
        nativeByteBuffer = obj;
    }
    public NativeByteBuffer(boolean calculate){
        nativeByteBuffer = ReflectHelper.newInstance(ClassLoad.getClass(ClassNames.NATIVE_BYTE_BUFFER), calculate);
    }

    public void reuse(){
        ReflectHelper.callMethod(nativeByteBuffer, Obfuscate.getMethodName("NativeByteBuffer", "reuse"));
    }

    public int readInt32(boolean exception) {
        return (int) ReflectHelper.callMethod(nativeByteBuffer, Obfuscate.getMethodName("NativeByteBuffer","readInt32"), exception);
    }

    public void position(int i) {
        ReflectHelper.callMethod(nativeByteBuffer, Obfuscate.getMethodName("NativeByteBuffer","position"), i);
    }

    public void writeInt32(int i) {
        ReflectHelper.callMethod(nativeByteBuffer, Obfuscate.getMethodName("NativeByteBuffer","writeInt32"), i);
    }

    /**
     * Resolves the unique instance {@link ByteBuffer} field on Telegram's {@code NativeByteBuffer}
     * (verified across all 19 supported clients, including R8-obfuscated builds).
     */
    public static Field findByteBufferField(Class<?> cls) {
        if (cls == null) return null;
        Field direct = ReflectHelper.findFieldIfExists(cls, "buffer");
        if (direct != null && !Modifier.isStatic(direct.getModifiers())
                && ByteBuffer.class.isAssignableFrom(direct.getType())) {
            direct.setAccessible(true);
            return direct;
        }
        Field match = null;
        int count = 0;
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())
                        && ByteBuffer.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    match = f;
                    count++;
                }
            }
        }
        return count == 1 ? match : null;
    }

    public ByteBuffer getByteBuffer() {
        if (nativeByteBuffer == null) return null;
        if (!bufferFieldScanned) {
            cachedBufferField = findByteBufferField(nativeByteBuffer.getClass());
            bufferFieldScanned = true;
        }
        Field f = cachedBufferField;
        if (f == null) return null;
        try {
            Object val = f.get(nativeByteBuffer);
            return val instanceof ByteBuffer ? (ByteBuffer) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Reads all bytes {@code [0..limit)} into a fresh {@code byte[]} without modifying
     * this buffer's current position or limit.
     */
    public byte[] readAllBytes() {
        ByteBuffer bb = getByteBuffer();
        if (bb == null) return null;
        try {
            ByteBuffer dup = bb.duplicate();
            int len = dup.limit();
            if (len <= 0 || len > MAX_READ_BYTES) return null;
            dup.position(0);
            byte[] out = new byte[len];
            dup.get(out);
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Allocates a Telegram {@code NativeByteBuffer(int)} populated with {@code bytes}
     * positioned at {@code 0} with {@code limit = bytes.length}. Caller MUST invoke {@link #reuse()}.
     */
    public static NativeByteBuffer fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_READ_BYTES) return null;
        try {
            Class<?> cls = ClassLoad.getClass(ClassNames.NATIVE_BYTE_BUFFER);
            if (cls == null) return null;
            if (!sizeCtorScanned) {
                Constructor<?> ctor = null;
                try {
                    ctor = cls.getDeclaredConstructor(int.class);
                    ctor.setAccessible(true);
                } catch (Throwable ignored) {}
                cachedSizeCtor = ctor;
                sizeCtorScanned = true;
            }
            Constructor<?> ctor = cachedSizeCtor;
            if (ctor == null) return null;
            Object raw = ctor.newInstance(bytes.length);
            if (raw == null) return null;
            NativeByteBuffer wrapped = new NativeByteBuffer(raw);
            ByteBuffer bb = wrapped.getByteBuffer();
            if (bb == null || bb.capacity() < bytes.length) {
                try { wrapped.reuse(); } catch (Throwable ignored) {}
                return null;
            }
            bb.position(0);
            bb.limit(bytes.length);
            bb.put(bytes);
            bb.position(0);
            return wrapped;
        } catch (Throwable ignored) {
            return null;
        }
    }

}
