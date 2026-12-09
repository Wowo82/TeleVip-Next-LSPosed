package com.magiii.televipnext.virtuals.messenger;

import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;

/**
 * Virtual wrapper around Telegram's obfuscated FileUploadOperation instance.
 */
public class FileUploadOperation {

    private final Object fileOperation;

    public FileUploadOperation(Object fileOperation) {
        this.fileOperation = fileOperation;
    }

    public byte[] getReadBuffer() {
        return (byte[]) ReflectHelper.getObjectField(fileOperation, Obfuscate.getFieldName("FileUploadOperation", "readBuffer"));
    }

    public int getUploadChunkSize() {
        return ReflectHelper.getIntField(fileOperation, Obfuscate.getFieldName("FileUploadOperation", "uploadChunkSize"));
    }

    public void setUploadChunkSize(int v) {
        ReflectHelper.setIntField(fileOperation, Obfuscate.getFieldName("FileUploadOperation", "uploadChunkSize"), v);
    }

    public int getMaxRequestsCount() {
        return ReflectHelper.getIntField(fileOperation, Obfuscate.getFieldName("FileUploadOperation", "maxRequestsCount"));
    }

    public void setMaxRequestsCount(int v) {
        ReflectHelper.setIntField(fileOperation, Obfuscate.getFieldName("FileUploadOperation", "maxRequestsCount"), v);
    }

    public int getUploadConnectionsCount() {
        return readSmallIntField(
                fileOperation,
                Obfuscate.getFieldName("FileUploadOperation", "uploadConnectionsCount"));
    }

    public void setUploadConnectionsCount(int v) {
        writeSmallIntField(
                fileOperation,
                Obfuscate.getFieldName("FileUploadOperation", "uploadConnectionsCount"),
                v);
    }

    public int[] getUploadRequestsPerConnection() {
        String fieldName = Obfuscate.getFieldName("FileUploadOperation", "uploadRequestsPerConnection");
        if (ReflectHelper.findFieldIfExists(fileOperation.getClass(), fieldName) == null) {
            return null;
        }
        return (int[]) ReflectHelper.getObjectField(fileOperation, fieldName);
    }

    static int readSmallIntField(Object target, String fieldName) {
        if (target == null || fieldName == null) return 0;
        Field field = ReflectHelper.findFieldIfExists(target.getClass(), fieldName);
        if (field == null) return 0;
        try {
            Class<?> type = field.getType();
            if (type == int.class) return field.getInt(target);
            if (type == byte.class) return field.getByte(target);
            if (type == short.class) return field.getShort(target);
        } catch (Throwable ignored) {
        }
        return 0;
    }

    static void writeSmallIntField(Object target, String fieldName, int value) {
        if (target == null || fieldName == null) return;
        Field field = ReflectHelper.findFieldIfExists(target.getClass(), fieldName);
        if (field == null) return;
        try {
            Class<?> type = field.getType();
            if (type == int.class) {
                field.setInt(target, value);
            } else if (type == byte.class) {
                int clamped = Math.max(Byte.MIN_VALUE, Math.min(Byte.MAX_VALUE, value));
                field.setByte(target, (byte) clamped);
            } else if (type == short.class) {
                int clamped = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
                field.setShort(target, (short) clamped);
            }
        } catch (Throwable ignored) {
        }
    }
}
