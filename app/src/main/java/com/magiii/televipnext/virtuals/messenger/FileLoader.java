package com.magiii.televipnext.virtuals.messenger;

import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.obfuscate.Obfuscate;

import java.io.File;
import java.lang.reflect.Method;

import com.magiii.televipnext.xposed.ReflectHelper;

public class FileLoader {

    Object fileLoader;

    public FileLoader(Object fileLoader){
        this.fileLoader = fileLoader;
    }

    public File getLocalFile(ImageLocation location) {
        return (File) ReflectHelper.callMethod(fileLoader, Obfuscate.getMethodName("FileLoader", "getLocalFile"), location.imageLocation);
    }

    public File getPathToMessage(Object rawTlMsg) {
        if (fileLoader == null || rawTlMsg == null) return null;
        try {
            String mapped = Obfuscate.getMethodName("FileLoader", "getPathToMessage");
            Class<?> msgCls = ClassLoad.getClass(ClassNames.MESSAGE);
            if (msgCls != null && mapped != null) {
                Method m = ReflectHelper.findMethodExactIfExists(fileLoader.getClass(), mapped, msgCls);
                if (m == null && !"getPathToMessage".equals(mapped)) {
                    m = ReflectHelper.findMethodExactIfExists(fileLoader.getClass(), "getPathToMessage", msgCls);
                }
                if (m != null) {
                    m.setAccessible(true);
                    Object r = m.invoke(fileLoader, rawTlMsg);
                    return r instanceof File ? (File) r : null;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static FileLoader getInstance(int num) {
        return new FileLoader(ReflectHelper.callStaticMethod(ClassLoad.getClass(ClassNames.FILE_LOADER), Obfuscate.getMethodName("FileLoader", "getInstance"), num));
    }

    public Object getFileLoaderObject() {
        return fileLoader;
    }

}
