package com.magiii.televipnext.features.otherFeatures;

import android.app.Activity;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;

import com.magiii.televipnext.Class.ClassLoad;
import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Clients.ClientManager;
import com.magiii.televipnext.base.BaseMethodHook;
import com.magiii.televipnext.hooks.HMethod;
import com.magiii.televipnext.language.Keys;
import com.magiii.televipnext.language.Translator;
import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.settings.ui.UiDialog;
import com.magiii.televipnext.utils.Utils;
import com.magiii.televipnext.virtuals.ActionBar.ActionBarMenuItem;
import com.magiii.televipnext.virtuals.SettingsIconResolver;
import com.magiii.televipnext.virtuals.ui.ChatActivity;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Adds "Go to first message" and "To the message" items to {@code ChatActivity}'s overflow menu
 * and hooks its own {@code ActionBar.actionBarMenuOnItemClick} listener directly in {@code createView}.
 */
public class ChatHook {

    // Keep IDs within signed byte range (-128..-2) because R8 narrows ActionBarMenuItem$Item.id to byte in Telegram 13.4+.
    private static final int ID_TO_THE_BEGINNING = -117;
    private static final int ID_TO_THE_MESSAGE = -118;
    // 1970-01-02 UTC: strictly > 0 even after UTC-12 offset, earlier than any Telegram or imported chat message.
    private static final int FIRST_MESSAGE_DATE = 86400;

    private static volatile boolean initialized = false;
    private static final Set<Class<?>> HOOKED_CLICK_CLASSES =
            Collections.synchronizedSet(new HashSet<>());

    public static void init() {
        if (initialized || ClientManager.is(ClientManager.Client.Nagram)
                || ClientManager.is(ClientManager.Client.TelegramPlus)
                || ClientManager.is(ClientManager.Client.EntinyGram)) {
            return;
        }
        initialized = true;
        try {
            Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
            if (chatCls == null) {
                initialized = false;
                return;
            }
            String createViewName = Obfuscate.getMethodName("ChatActivity", "createView");
            Method createViewMethod = ReflectHelper.findMethodInHierarchy(chatCls, createViewName, Context.class);
            if (createViewMethod == null) {
                initialized = false;
                return;
            }

            HMethod.hookMethod(createViewMethod, new BaseMethodHook() {
                @Override
                protected void afterMethod(MethodHookParam param) {
                    try {
                        ChatActivity chatActivity = new ChatActivity(param.thisObject);
                        ActionBarMenuItem headerItem = chatActivity.getHeaderItem();
                        if (headerItem.getActionBarMenuItem() != null) {
                            if (!ClientManager.is(ClientManager.Client.iMe)
                                    && !ClientManager.is(ClientManager.Client.iMeWeb)
                                    && !ClientManager.is(ClientManager.Client.TelegramPlus)
                                    && !ClientManager.is(ClientManager.Client.XPlus)
                                    && !ClientManager.is(ClientManager.Client.forkgram)
                                    && !ClientManager.is(ClientManager.Client.forkgramBeta)) {
                                int upRes = SettingsIconResolver.resolveDrawableId("msg_go_up");
                                headerItem.lazilyAddSubItem(
                                        ID_TO_THE_BEGINNING, upRes, Translator.get(Keys.ToTheBeginning));
                            }
                            int orderRes = SettingsIconResolver.resolveDrawableId("player_new_order");
                            headerItem.lazilyAddSubItem(
                                    ID_TO_THE_MESSAGE, orderRes, Translator.get(Keys.ToTheMessage));
                        }

                        Object actionBar = chatActivity.getActionBar();
                        if (actionBar == null) return;
                        String cbField = Obfuscate.getFieldName("ActionBar", "actionBarMenuOnItemClick");
                        if (ReflectHelper.findFieldIfExists(actionBar.getClass(), cbField) == null) return;
                        Object listener = ReflectHelper.getObjectField(actionBar, cbField);
                        if (listener != null) {
                            hookOnItemClick(listener.getClass());
                        }
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            });
        } catch (Throwable t) {
            initialized = false;
            Logger.e(t);
        }
    }

    private static void hookOnItemClick(Class<?> listenerCls) {
        if (listenerCls == null || !HOOKED_CLICK_CLASSES.add(listenerCls)) return;
        try {
            String onItemClickName = Obfuscate.getMethodName("ActionBar$ActionBarMenuOnItemClick", "onItemClick");
            Method m = ReflectHelper.findMethodExactIfExists(listenerCls, onItemClickName, int.class);
            if (m == null) {
                HOOKED_CLICK_CLASSES.remove(listenerCls);
                return;
            }
            HMethod.hookMethod(m, new BaseMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) {
                            return;
                        }
                        int id = (Integer) param.args[0];
                        if (id != ID_TO_THE_BEGINNING && id != ID_TO_THE_MESSAGE) {
                            return;
                        }

                        Object outerChat = resolveOuterChatActivity(param.thisObject);
                        if (outerChat == null) return;

                        param.setResult(null);
                        ChatActivity chat = new ChatActivity(outerChat);

                        if (id == ID_TO_THE_BEGINNING) {
                            if (!chat.jumpToDate(FIRST_MESSAGE_DATE)) {
                                chat.scrollToMessageId(1, 0, true, 0, true, 0);
                            }
                        } else {
                            Activity activity = Utils.getCurrentActivity();
                            if (activity == null || activity.isFinishing()) return;

                            EditText input = UiDialog.createEditText(
                                    activity,
                                    Translator.get(Keys.InputMessageId),
                                    InputType.TYPE_CLASS_NUMBER);

                            new UiDialog.Builder(activity)
                                    .setTitle(Translator.get(Keys.InputMessageId))
                                    .setView(input)
                                    .setPositiveButton(Translator.get(Keys.Done), () -> {
                                        String text = input.getText().toString().trim();
                                        if (!text.isEmpty()) {
                                            try {
                                                int msgId = Integer.parseInt(text);
                                                if (msgId > 0) {
                                                    chat.scrollToMessageId(msgId, 0, true, 0, true, 0);
                                                }
                                            } catch (NumberFormatException ignored) {
                                            }
                                        }
                                    })
                                    .setNegativeButton(Translator.get(Keys.Cancel), null)
                                    .show();
                        }
                    } catch (Throwable t) {
                        Logger.e(t);
                    }
                }
            });
        } catch (Throwable t) {
            HOOKED_CLICK_CLASSES.remove(listenerCls);
            Logger.e(t);
        }
    }

    private static Object resolveOuterChatActivity(Object listener) {
        if (listener == null) return null;
        Class<?> chatCls = ClassLoad.getClass(ClassNames.CHAT_ACTIVITY, Utils.classLoader, false);
        if (chatCls == null) return null;

        for (Class<?> c = listener.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && f.getType() == chatCls) {
                    try {
                        f.setAccessible(true);
                        Object val = f.get(listener);
                        if (chatCls.isInstance(val)) return val;
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }
}
