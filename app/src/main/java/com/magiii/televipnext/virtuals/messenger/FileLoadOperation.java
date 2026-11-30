package com.magiii.televipnext.virtuals.messenger;

import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;

public class FileLoadOperation {

    private final Object fileOperation;

    public FileLoadOperation(Object fileOperation){ this.fileOperation = fileOperation; }

    private void setIntFieldIfPresent(String mappedKey, int v) {
        if (fileOperation == null) return;
        String fieldName = Obfuscate.getFieldName("FileLoadOperation", mappedKey);
        Field field = ReflectHelper.findFieldIfExists(fileOperation.getClass(), fieldName);
        if (field == null) return;
        try {
            field.setAccessible(true);
            Class<?> type = field.getType();
            if (type == byte.class) {
                field.setByte(fileOperation, (byte) Math.max(Byte.MIN_VALUE, Math.min(Byte.MAX_VALUE, v)));
            } else if (type == short.class) {
                field.setShort(fileOperation, (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v)));
            } else {
                ReflectHelper.setIntField(fileOperation, fieldName, v);
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    public void setDownloadChunkSizeBig(int v){
        setIntFieldIfPresent("downloadChunkSizeBig", v);
    }

    public void setMaxDownloadRequests(int v){
        setIntFieldIfPresent("maxDownloadRequests", v);
    }

    public void setMaxDownloadRequestsBig(int v){
        setIntFieldIfPresent("maxDownloadRequestsBig", v);
    }

    public void setMaxCdnParts(int v){
        setIntFieldIfPresent("maxCdnParts", v);
    }

}
