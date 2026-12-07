package com.magiii.televipnext.application;

import android.content.Context;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.xposed.ReflectHelper;

public class ApplicationLoaderHook {

    private static volatile Context applicationContext;

    /** Returns the already-cached application context without triggering class loading or logging. */
    public static Context peekApplicationContext() {
        return applicationContext;
    }

    public static Context getApplicationContext() {
        Context ctx = applicationContext;
        if (ctx == null && Utils.classLoader != null) {
            Class<?> cls = ClassLoad.getClass(ClassNames.APPLICATION_LOADER, Utils.classLoader, false);
            if (cls != null) {
                ctx = (Context) ReflectHelper.getStaticObjectField(
                        cls,
                        Obfuscate.getFieldName("ApplicationLoader", "applicationContext")
                );
                if (ctx != null) {
                    applicationContext = ctx;
                }
            }
        }
        return ctx;
    }
}