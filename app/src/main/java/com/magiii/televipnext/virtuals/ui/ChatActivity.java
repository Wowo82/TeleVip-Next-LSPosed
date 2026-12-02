package com.magiii.televipnext.virtuals.ui;

import android.view.View;

import com.magiii.televipnext.logging.Logger;
import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.virtuals.ActionBar.ActionBarMenuItem;
import com.magiii.televipnext.virtuals.messenger.MessageObject;
import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Method;

public class ChatActivity {

    final Object chatActivity;

    public ChatActivity(Object obj) {
        chatActivity = obj;
    }

    public MessageObject getSelectedObject() {
        return new MessageObject(ReflectHelper.getObjectField(chatActivity, Obfuscate.getFieldName("ChatActivity", "selectedObject")));
    }

    public Object getActionBar() {
        if (chatActivity == null) return null;
        return ReflectHelper.getObjectField(chatActivity, Obfuscate.getFieldName("BaseFragment", "actionBar"));
    }

    public ActionBarMenuItem getHeaderItem() {
        return new ActionBarMenuItem(ReflectHelper.getObjectField(chatActivity, Obfuscate.getFieldName("ChatActivity", "headerItem")));
    }

    public View getPinnedMessageView() {
        return (View) ReflectHelper.getObjectField(chatActivity, Obfuscate.getFieldName("ChatActivity", "pinnedMessageView"));
    }

    public void scrollToMessageId(int id, int fromMessageId, boolean select, int loadIndex, boolean forceScroll, int forcePinnedMessageId) {
        if (chatActivity == null) return;
        String mName = Obfuscate.getMethodName("ChatActivity", "scrollToMessageId");
        Method m = findScrollToMessageIdMethod(chatActivity.getClass(), mName);
        if (m == null) return;
        Object[] args = buildScrollToMessageIdArgs(
                m.getParameterTypes(), id, fromMessageId, select, loadIndex, forceScroll, forcePinnedMessageId);
        if (args == null) return;
        try {
            m.invoke(chatActivity, args);
        } catch (Throwable t) {
            Logger.e(t);
        }
    }

    public boolean jumpToDate(int date) {
        if (chatActivity == null) return false;
        String mName = Obfuscate.getMethodName("ChatActivity", "jumpToDate");
        Method m = findJumpToDateMethod(chatActivity.getClass(), mName);
        if (m == null) return false;
        try {
            m.invoke(chatActivity, date);
            return true;
        } catch (Throwable t) {
            Logger.e(t);
            return false;
        }
    }

    static Method findJumpToDateMethod(Class<?> cls, String mappedName) {
        if (cls == null) return null;
        for (String name : new String[]{mappedName, "jumpToDate"}) {
            if (name == null || name.isEmpty()) continue;
            Method m = ReflectHelper.findMethodInHierarchy(cls, name, int.class);
            if (m != null) return m;
        }
        return null;
    }

    static Method findScrollToMessageIdMethod(Class<?> cls, String mappedName) {
        if (cls == null) return null;
        for (String name : new String[]{mappedName, "scrollToMessageId"}) {
            if (name == null || name.isEmpty()) continue;
            Method m = ReflectHelper.findMethodInHierarchy(
                    cls, name, int.class, int.class, boolean.class, int.class, boolean.class, int.class);
            if (m != null) return m;
            m = ReflectHelper.findMethodInHierarchy(
                    cls, name, int.class, int.class, int.class, int.class, boolean.class, boolean.class);
            if (m != null) return m;
            m = ReflectHelper.findMethodInHierarchy(
                    cls, name, int.class, int.class, boolean.class, int.class, boolean.class, int.class,
                    Integer.class, byte[].class, Runnable.class);
            if (m != null) return m;
        }
        return null;
    }

    static Object[] buildScrollToMessageIdArgs(
            Class<?>[] pt,
            int id,
            int fromMessageId,
            boolean select,
            int loadIndex,
            boolean forceScroll,
            int forcePinnedMessageId) {
        if (isStandardSixArg(pt)) {
            return new Object[]{id, fromMessageId, select, loadIndex, forceScroll, forcePinnedMessageId};
        }
        if (isReorderedSixArg(pt)) {
            return new Object[]{id, fromMessageId, loadIndex, forcePinnedMessageId, select, forceScroll};
        }
        if (isNineArgCore(pt)) {
            return new Object[]{id, fromMessageId, select, loadIndex, forceScroll, forcePinnedMessageId, null, null, null};
        }
        return null;
    }

    private static boolean isStandardSixArg(Class<?>[] pt) {
        return pt.length == 6
                && pt[0] == int.class && pt[1] == int.class
                && pt[2] == boolean.class && pt[3] == int.class
                && pt[4] == boolean.class && pt[5] == int.class;
    }

    private static boolean isReorderedSixArg(Class<?>[] pt) {
        return pt.length == 6
                && pt[0] == int.class && pt[1] == int.class
                && pt[2] == int.class && pt[3] == int.class
                && pt[4] == boolean.class && pt[5] == boolean.class;
    }

    private static boolean isNineArgCore(Class<?>[] pt) {
        return pt.length == 9
                && pt[0] == int.class && pt[1] == int.class
                && pt[2] == boolean.class && pt[3] == int.class
                && pt[4] == boolean.class && pt[5] == int.class
                && pt[6] == Integer.class && pt[7] == byte[].class
                && pt[8] == Runnable.class;
    }
}
