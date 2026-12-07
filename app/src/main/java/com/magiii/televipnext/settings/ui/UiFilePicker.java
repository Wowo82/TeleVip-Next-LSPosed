package com.magiii.televipnext.settings.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Shared SAF document picker helper for TeleVip Next settings sheets (Vault Import,
 * future Settings Config Import, etc.). Installs a single idempotent {@code Activity.onActivityResult}
 * hook per host Activity class and routes only our private request code.
 */
public final class UiFilePicker {

    private static final int REQ_OPEN_DOCUMENT = 0x7458;

    public interface Callback {
        void onFilePicked(Uri uri);
    }

    private static final Set<Method> HOOKED_ACTIVITY_RESULT_METHODS =
            Collections.synchronizedSet(new HashSet<>());
    private static volatile Callback pendingCallback;

    private UiFilePicker() {}

    /**
     * Opens the system document picker with {@code primaryMime} (defaults to wildcard MIME) and
     * optional {@link Intent#EXTRA_MIME_TYPES}.
     */
    public static void openDocument(
            Activity activity,
            String primaryMime,
            String[] extraMimeTypes,
            Callback callback) {
        if (activity == null || activity.isFinishing() || callback == null) return;
        ensureActivityResultHook(activity);
        pendingCallback = callback;

        String mime = (primaryMime != null && !primaryMime.isEmpty()) ? primaryMime : "*/*";
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(mime);
            if (extraMimeTypes != null && extraMimeTypes.length > 0) {
                intent.putExtra(Intent.EXTRA_MIME_TYPES, extraMimeTypes);
            }
            activity.startActivityForResult(intent, REQ_OPEN_DOCUMENT);
            return;
        } catch (Throwable ignored) {}

        try {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            fallback.setType(mime);
            activity.startActivityForResult(fallback, REQ_OPEN_DOCUMENT);
        } catch (Throwable t) {
            pendingCallback = null;
            Logger.e(t);
            Toast.makeText(activity, Translator.get(Keys.DeletedImportFailed), Toast.LENGTH_SHORT).show();
        }
    }

    public static void clearPendingCallback() {
        pendingCallback = null;
    }

    private static void ensureActivityResultHook(Activity activity) {
        Method target = null;
        for (Class<?> c = activity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Method m = ReflectHelper.findMethodExactIfExists(c, "onActivityResult", int.class, int.class, Intent.class);
            if (m != null) {
                target = m;
                break;
            }
        }
        if (target == null || !HOOKED_ACTIVITY_RESULT_METHODS.add(target)) return;
        HMethod.hookMethod(target, new BaseMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                if (param.args == null || param.args.length < 3) return;
                if (!(param.args[0] instanceof Integer)) return;
                int reqCode = (Integer) param.args[0];
                if (reqCode != REQ_OPEN_DOCUMENT) return;

                param.setResult(null);
                Callback cb = pendingCallback;
                pendingCallback = null;
                if (cb == null) return;
                int resultCode = (param.args[1] instanceof Integer)
                        ? (Integer) param.args[1] : Activity.RESULT_CANCELED;
                Intent data = (param.args[2] instanceof Intent) ? (Intent) param.args[2] : null;
                if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                    cb.onFilePicked(data.getData());
                }
            }
        });
    }
}
