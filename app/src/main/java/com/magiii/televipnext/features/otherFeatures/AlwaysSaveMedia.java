package com.magiii.televipnext.features.otherFeatures;

import android.view.View;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.virtuals.ui.PhotoViewer;
import com.magiii.televipnext.xposed.XposedCompat;

public class AlwaysSaveMedia {
    public static void init() {
        try {
            Class<?> photoViewerCls = ClassLoad.getClass(ClassNames.PHOTO_VIEWER);
            if (photoViewerCls != null) {
                XposedCompat.hookAllMethods(
                        photoViewerCls,
                        Obfuscate.getMethodName("PhotoViewer", "setIsAboutToSwitchToIndex"),
                        new BaseMethodHook() {
                            @Override
                            protected void afterMethod(MethodHookParam param) {
                                if (param.args == null || param.args.length != 4) return;
                                final PhotoViewer photoViewer = new PhotoViewer(param.thisObject);
                                if (photoViewer.getGalleryButton() != null) {
                                    photoViewer.getGalleryButton().setVisibility(View.VISIBLE);
                                }
                            }
                        });
            }
        } catch (Throwable t) {
            Logger.e(t);
        }
    }
}