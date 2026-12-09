package com.magiii.televipnext.features.media;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;

import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Configs.ConfigManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.ArgsResolver;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.virtuals.tgnet.TLRPC;
import com.magiii.televipnext.virtuals.ui.Cells.ChatMessageCell;
import com.magiii.televipnext.virtuals.ui.PhotoViewer;
import com.magiii.televipnext.virtuals.ui.SecretMediaViewer;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class SecretMediaSave {

    public static final int VIEW_ONCE_TTL = 0x7FFFFFFF;

    public static boolean isEnable = false;

    public static long id;
    public static File pathImage;

    public static void init() {
        try {
            if (!isEnable) {
                isEnable = true;
                Class<?> msgObjCls = ClassLoad.getClass(ClassNames.MESSAGE_OBJECT);
                if (msgObjCls != null) {
                    BaseMethodHook secretFalseHook = new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            if (ConfigManager.secretMediaSave != null && ConfigManager.secretMediaSave.isEnable()) {
                                param.setResult(false);
                            }
                        }
                    };
                    List<Method> secretMethods = findSecretZeroArgMethods(
                            msgObjCls,
                            Obfuscate.getMethodName("MessageObject", "isSecret"),
                            Obfuscate.getMethodName("MessageObject", "isSecretMedia"));
                    for (Method m : secretMethods) {
                        HMethod.hookMethod(m, secretFalseHook);
                    }
                }
                if (ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL_DELEGATE) != null) {
                    HMethod.hookMethod(ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL_DELEGATE), Obfuscate.getMethodName("ChatActivity$ChatMessageCellDelegate", "didPressImage"), ArgsResolver.merge("didPressImage", new Class[]{ClassLoad.getClass(ClassNames.CHAT_MESSAGE_CELL), float.class, float.class, boolean.class}, new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            try {
                                boolean saveOn = ConfigManager.secretMediaSave != null && ConfigManager.secretMediaSave.isEnable();
                                boolean preventOn = ConfigManager.preventMedia != null && ConfigManager.preventMedia.isEnable();
                                if ((saveOn || preventOn) && param.args[0] != null) {
                                    ChatMessageCell messageCell = new ChatMessageCell(param.args[0]);
                                    if (messageCell.getChatMessageCell() != null) {
                                        MessageObject messageObject = messageCell.getMessageObject();
                                        if (messageObject.getMessageObject() != null) {
                                            TLRPC.Message message = messageObject.getMessageOwner();
                                            if (message != null && message.get_Message() != null) {
                                                clearSecretTtl(message.get_Message(), saveOn, preventOn);
                                            }
                                        }
                                        if (saveOn) {
                                            bindPhotoViewerToActivity(messageCell);
                                        }
                                    }
                                }
                            } catch (Throwable e) {
                                Logger.e(e);
                            }
                        }
                    }));
                }

                if (ClassLoad.getClass(ClassNames.FILE_LOADER) != null) {
                    HMethod.hookMethod(ClassLoad.getClass(ClassNames.FILE_LOADER), Obfuscate.getMethodName("FileLoader", "getPathToMessage"), ArgsResolver.merge("getPathToMessage", new Class[]{ClassLoad.getClass(ClassNames.MESSAGE)}, new BaseMethodHook() {
                        @Override
                        protected void beforeMethod(MethodHookParam param) {
                            try {
                                if (ConfigManager.secretMediaSave != null && ConfigManager.secretMediaSave.isEnable() && param.args[0] != null && pathImage != null) {
                                    TLRPC.Message message = new TLRPC.Message(param.args[0]);
                                    if (message.getId() == id) {
                                        param.setResult(pathImage);
                                    }
                                }
                            } catch (Throwable e) {
                                Logger.e(e);
                            }
                        }
                    }));
                }

                // Always install SecretMediaViewer.openMedia hook so live toggle works without restarting.
                SecretMediaViewer.openMedia();
            }
        } catch (Throwable e) {
            Logger.e(e);
        }
    }

    /**
     * Clears both legacy {@code TLRPC$Message.ttl} and modern {@code TLRPC$MessageMedia.ttl_seconds}
     * according to active feature toggles.
     */
    public static boolean clearSecretTtl(Object rawMessageOwner, boolean clearAllTimed, boolean clearViewOnce) {
        if (rawMessageOwner == null || (!clearAllTimed && !clearViewOnce)) return false;
        String ttlField = resolveFieldName("TLRPC$Message", "ttl");
        String mediaField = resolveFieldName("TLRPC$Message", "media");
        String ttlSecField = resolveFieldName("TLRPC$MessageMedia", "ttl_seconds");
        return clearSecretTtlWithNames(rawMessageOwner, ttlField, mediaField, ttlSecField, clearAllTimed, clearViewOnce);
    }

    static boolean clearSecretTtlWithNames(
            Object rawMessageOwner,
            String ttlFieldName,
            String mediaFieldName,
            String ttlSecondsFieldName,
            boolean clearAllTimed,
            boolean clearViewOnce) {
        if (rawMessageOwner == null || (!clearAllTimed && !clearViewOnce)) return false;
        boolean changed = false;
        try {
            Field ttlF = findIntField(rawMessageOwner.getClass(), ttlFieldName, "ttl");
            if (ttlF != null) {
                int ttl = ttlF.getInt(rawMessageOwner);
                if ((clearAllTimed && ttl > 0) || (clearViewOnce && ttl == VIEW_ONCE_TTL)) {
                    ttlF.setInt(rawMessageOwner, 0);
                    changed = true;
                }
            }
        } catch (Throwable ignored) {}

        try {
            Field mediaF = findObjectField(rawMessageOwner.getClass(), mediaFieldName, "media");
            if (mediaF != null) {
                Object media = mediaF.get(rawMessageOwner);
                if (media != null) {
                    Field ttlSecF = findIntField(media.getClass(), ttlSecondsFieldName, "ttl_seconds");
                    if (ttlSecF != null) {
                        int ttlSec = ttlSecF.getInt(media);
                        if ((clearAllTimed && ttlSec > 0) || (clearViewOnce && ttlSec == VIEW_ONCE_TTL)) {
                            ttlSecF.setInt(media, 0);
                            changed = true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return changed;
    }

    static List<Method> findSecretZeroArgMethods(Class<?> msgObjCls, String... methodNames) {
        List<Method> result = new ArrayList<>();
        if (msgObjCls == null || methodNames == null) return result;
        Set<Method> seen = new LinkedHashSet<>();
        for (String name : methodNames) {
            if (name == null || name.isEmpty()) continue;
            for (Class<?> cur = msgObjCls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
                for (Method m : cur.getDeclaredMethods()) {
                    if (!Modifier.isStatic(m.getModifiers())
                            && name.equals(m.getName())
                            && m.getParameterCount() == 0
                            && m.getReturnType() == boolean.class) {
                        m.setAccessible(true);
                        if (seen.add(m)) {
                            result.add(m);
                        }
                        break;
                    }
                }
            }
        }
        return result;
    }

    private static String resolveFieldName(String owner, String field) {
        try {
            return Obfuscate.getFieldName(owner, field);
        } catch (Throwable ignored) {
            return field;
        }
    }

    private static Field findIntField(Class<?> cls, String preferred, String fallback) {
        Field f = preferred != null ? ReflectHelper.findFieldIfExists(cls, preferred) : null;
        if (f == null && fallback != null && !fallback.equals(preferred)) {
            f = ReflectHelper.findFieldIfExists(cls, fallback);
        }
        if (f != null && f.getType() == int.class) {
            f.setAccessible(true);
            return f;
        }
        return null;
    }

    private static Field findObjectField(Class<?> cls, String preferred, String fallback) {
        Field f = preferred != null ? ReflectHelper.findFieldIfExists(cls, preferred) : null;
        if (f == null && fallback != null && !fallback.equals(preferred)) {
            f = ReflectHelper.findFieldIfExists(cls, fallback);
        }
        if (f != null && !f.getType().isPrimitive()) {
            f.setAccessible(true);
            return f;
        }
        return null;
    }

    private static void bindPhotoViewerToActivity(ChatMessageCell cell) {
        try {
            if (!(cell.getChatMessageCell() instanceof View)) return;
            View view = (View) cell.getChatMessageCell();
            Context context = view.getContext();
            Activity activity = extractActivityFromContext(context);
            if (activity == null) return;

            PhotoViewer.getInstance().setParentActivity(activity);
        } catch (Throwable ignored) {}
    }

    private static Activity extractActivityFromContext(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
