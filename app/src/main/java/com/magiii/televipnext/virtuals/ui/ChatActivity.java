package com.magiii.televipnext.virtuals.ui;

import android.view.View;

import com.magiii.televipnext.obfuscate.Obfuscate;
import com.magiii.televipnext.virtuals.ActionBar.ActionBarMenuItem;
import com.magiii.televipnext.virtuals.messenger.MessageObject;

import com.magiii.televipnext.xposed.ReflectHelper;

import java.lang.reflect.Method;

public class ChatActivity {

    final Object chatActivity;

    public ChatActivity(Object obj){
        chatActivity = obj;
    }

    public MessageObject getSelectedObject(){
        return new MessageObject(ReflectHelper.getObjectField(chatActivity, Obfuscate.getFieldName("ChatActivity","selectedObject")));
    }

    public ActionBarMenuItem getHeaderItem(){
        return new ActionBarMenuItem(ReflectHelper.getObjectField(chatActivity, Obfuscate.getFieldName("ChatActivity", "headerItem")));
    }
    public View getPinnedMessageView(){
        return (View) ReflectHelper.getObjectField(chatActivity, Obfuscate.getFieldName("ChatActivity", "pinnedMessageView"));
    }

    public void scrollToMessageId(int id, int fromMessageId, boolean select, int loadIndex, boolean forceScroll, int forcePinnedMessageId){
        String mName = Obfuscate.getMethodName("ChatActivity", "scrollToMessageId");
        Class<?> cls = chatActivity.getClass();
        Method m = ReflectHelper.findMethodExactIfExists(
                cls, mName, int.class, int.class, boolean.class, int.class, boolean.class, int.class);
        if (m != null) {
            ReflectHelper.callMethod(chatActivity, mName, id, fromMessageId, select, loadIndex, forceScroll, forcePinnedMessageId);
            return;
        }
        m = ReflectHelper.findMethodExactIfExists(
                cls, mName, int.class, int.class, int.class, int.class, boolean.class, boolean.class);
        if (m != null) {
            ReflectHelper.callMethod(chatActivity, mName, id, fromMessageId, loadIndex, forcePinnedMessageId, select, forceScroll);
            return;
        }
        ReflectHelper.callMethod(chatActivity, mName, id, fromMessageId, select, loadIndex, forceScroll, forcePinnedMessageId);
    }

}
